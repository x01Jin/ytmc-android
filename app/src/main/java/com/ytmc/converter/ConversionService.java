package com.ytmc.converter;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Conversion pipeline port of desktop conversionService.ts + jobManager.ts.
 * Desktop runs one yt-dlp process with postprocessor args (trim via
 * --download-sections, gain via ExtractAudio -af, thumbnail embedding
 * via yt-dlp). On Android there is no ffmpeg executable for yt-dlp to
 * shell out to, so the pipeline is: yt-dlp downloads the native stream
 * raw, FFmpegKit transcodes/trims/applies gain, then an FFmpegKit pass
 * writes metadata and cover. Job JSON fields, stage messages, progress
 * scaling (download percent * 0.75 capped at 75), single-concurrency
 * reserve, and error texts mirror desktop.
 */
public class ConversionService {

    private static final String TAG = "YtmcConvert";
    private static final long CONVERSION_TIMEOUT_MS = 30 * 60 * 1000L;
    private static final Pattern BOT_PATTERN = Pattern.compile(
            "sign in to confirm|not a bot|bot|login_required|cookies-from-browser|403",
            Pattern.CASE_INSENSITIVE);

    public static class ConvertOptions {
        public String url;
        public String format;
        public String bitrate;
        public String trimStart;
        public String trimEnd;
        public int volumeBoost = 100;
        public boolean embedThumbnail = true;
    }

    private final Context appContext;
    private final JobManager jobManager;
    private final SettingsService settingsService;
    private final HistoryStore historyStore;
    private final LibraryStore libraryStore;
    private final CookieService cookieService;
    private final MetadataService metadataService;

    private final AtomicBoolean slotBusy = new AtomicBoolean(false);
    private final java.util.concurrent.ExecutorService executor =
            Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService watchdog =
            Executors.newSingleThreadScheduledExecutor();
    private final Set<String> cancelledJobs =
            Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final java.util.Map<String, ScheduledFuture<?>> watchdogFutures =
            new ConcurrentHashMap<>();
    private volatile PowerManager.WakeLock wakeLock;
    private volatile long currentFfmpegSessionId = -1;

    public ConversionService(Context appContext, JobManager jobManager,
                             SettingsService settingsService, HistoryStore historyStore,
                             LibraryStore libraryStore, CookieService cookieService,
                             MetadataService metadataService) {
        this.appContext = appContext;
        this.jobManager = jobManager;
        this.settingsService = settingsService;
        this.historyStore = historyStore;
        this.libraryStore = libraryStore;
        this.cookieService = cookieService;
        this.metadataService = metadataService;
    }

    public JobManager getJobManager() {
        return jobManager;
    }

    public boolean cancelConversion(String jobId) {
        JSONObject job = jobManager.getJob(jobId);
        if (job == null) {
            return false;
        }
        String status = job.optString("status", "");
        if (status.equals("completed") || status.equals("error")) {
            return false;
        }
        cancelledJobs.add(jobId);
        boolean stopped = false;
        try {
            stopped = YoutubeDL.getInstance().destroyProcessById(jobId);
        } catch (Exception ignored) {
        }
        try {
            long sessionId = currentFfmpegSessionId;
            if (sessionId >= 0) {
                FFmpegKit.cancel(sessionId);
            } else {
                FFmpegKit.cancel();
            }
            stopped = true;
        } catch (Exception ignored) {
        }
        return stopped;
    }

    public JSONObject startConversion(ConvertOptions options) throws Exception {
        if (!isTrimValue(options.trimStart, false)) {
            throw new IllegalArgumentException("Invalid trim start. Use seconds or MM:SS.");
        }
        if (!isTrimValue(options.trimEnd, true)) {
            throw new IllegalArgumentException("Invalid trim end. Use seconds, MM:SS, or leave empty.");
        }
        if (!(options.volumeBoost == 100 || options.volumeBoost == 125 || options.volumeBoost == 150)) {
            throw new IllegalArgumentException("Invalid volume boost. Allowed values are 100, 125, 150.");
        }
        UrlService.Parsed parsed = UrlService.parseYouTubeInput(options.url);
        if (!parsed.isValid || parsed.videoId == null || parsed.canonicalUrl == null) {
            throw new IllegalArgumentException("Invalid YouTube URL or Video ID provided");
        }
        // Ensure internal downloads dir exists like desktop ensureDownloadsDir.
        try {
            settingsService.updateDownloadsDir(null);
        } catch (Exception ignored) {
            // SAF URI or already-configured dir: update with current value
            // is a no-op validation in our port; ignore failures here.
        }

        String format = sanitizeFormat(options.format);
        String bitrate = sanitizeBitrate(options.bitrate);
        if (!slotBusy.compareAndSet(false, true)) {
            throw new Exception("Another conversion is already running. Wait for it to finish.");
        }
        boolean handedOff = false;
        try {
            JSONObject oembed = metadataService.fetchOEmbed(parsed.canonicalUrl);
            String rawTitle = oembed != null && !oembed.optString("title", "").isEmpty()
                    ? oembed.optString("title") : "Track_" + parsed.videoId;
            String rawAuthor = oembed != null && !oembed.optString("author", "").isEmpty()
                    ? oembed.optString("author") : "YouTube";
            String thumbnail = oembed != null && !oembed.optString("thumbnail", "").isEmpty()
                    ? oembed.optString("thumbnail")
                    : "https://i.ytimg.com/vi/" + parsed.videoId + "/hqdefault.jpg";

            String jobId = UUID.randomUUID().toString();
            String extLabel = format.equals("best") ? "opus" : format;
            String displayFileName = buildDisplayFileName(rawAuthor, rawTitle, extLabel);
            JSONObject job = jobManager.createJob(
                    jobId, parsed.videoId, rawTitle, rawAuthor, thumbnail, format, bitrate);
            try {
                ConversionForegroundService.start(appContext, rawTitle, "Initializing conversion job…", 0);
            } catch (Exception serviceError) {
                // Android refuses foreground-service starts from the
                // background. The conversion still runs in-process;
                // only the persistent notification is missing.
                Log.w(TAG, "FGS_START_DENIED err=" + serviceError);
            }
            acquireWakeLock();
            handedOff = true;
            watchdogFutures.put(jobId, watchdog.schedule(() -> {
                if (!jobManager.isFinished(jobId)) {
                    cancelledJobs.add(jobId);
                    cancelConversion(jobId);
                    update(jobId, JobManager.patch(
                            "status", "error",
                            "error", "Conversion timed out after 30 minutes and was stopped."));
                }
            }, CONVERSION_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            executor.execute(() -> runJob(jobId, parsed.canonicalUrl, parsed.videoId,
                    format, bitrate, displayFileName, options));
            return new JSONObject(job.toString());
        } finally {
            if (!handedOff) {
                slotBusy.set(false);
            }
        }
    }

    private void runJob(String jobId, String canonicalUrl, String videoId,
                        String format, String bitrate, String displayFileName,
                        ConvertOptions options) {
        File workDir = new File(new File(appContext.getCacheDir(), "convert"), jobId);
        try {
            //noinspection ResultOfMethodCallIgnored
            workDir.mkdirs();
            boolean nativeFamily = format.equals("best") || format.equals("opus") || format.equals("m4a");
            update(jobId, JobManager.patch(
                    "status", "downloading",
                    "progress", 5,
                    "stageMessage", nativeFamily
                            ? "Fetching highest native audio stream directly from YouTube..."
                            : "Connecting to YouTube audio stream for "
                                    + format.toUpperCase(java.util.Locale.ROOT) + " conversion..."));

            File rawFile = downloadRaw(jobId, canonicalUrl, workDir);
            checkCancelled(jobId);
            String actualExt = extensionOf(rawFile.getName());
            String targetExt = targetExtension(format, actualExt);
            boolean hasGain = options.volumeBoost != 100;
            boolean hasTrim = (options.trimStart != null && !options.trimStart.trim().isEmpty())
                    || (options.trimEnd != null && !options.trimEnd.trim().isEmpty());
            boolean transcode = !(nativeFamily)
                    || (nativeFamily && (hasGain || hasTrim))
                    || !targetExt.equals(actualExt);

            File stageFile = rawFile;
            if (transcode) {
                update(jobId, JobManager.patch(
                        "status", "converting",
                        "progress", 80,
                        "stageMessage", "Converting to " + format.toUpperCase(java.util.Locale.ROOT)
                                + " (" + bitrate + ")..."));
                stageFile = ffmpegConvert(jobId, rawFile, workDir, format, bitrate,
                        targetExt, options);
                checkCancelled(jobId);
            }

            boolean tagged = false;
            if (options.embedThumbnail) {
                update(jobId, JobManager.patch("stageMessage", "Writing title, artist and album artwork..."));
                File cover = downloadCover(workDir, jobManager.getJob(jobId).optString("thumbnail", ""));
                File taggedFile = new File(workDir, "tagged." + targetExt);
                try {
                    ffmpegTag(stageFile, cover, taggedFile,
                            jobManager.getJob(jobId).optString("title", ""),
                            jobManager.getJob(jobId).optString("author", ""));
                    stageFile = taggedFile;
                    tagged = true;
                    checkCancelled(jobId);
                } catch (Exception tagError) {
                    String msg = firstLine(tagError.getMessage());
                    update(jobId, JobManager.patch(
                            "tagWarning", "Metadata tagging failed: " + msg + ". Audio is intact."));
                    Log.w(TAG, "tagging failed job=" + jobId + ": " + tagError);
                }
            }

            finishConversion(jobId, canonicalUrl, videoId, format, displayFileName,
                    stageFile, targetExt, tagged);
        } catch (Exception e) {
            if (cancelledJobs.contains(jobId)) {
                update(jobId, JobManager.patch(
                        "status", "error",
                        "error", "Conversion cancelled.",
                        "stageMessage", "Conversion cancelled."));
            } else {
                String errStr = String.valueOf(e);
                boolean isBot = BOT_PATTERN.matcher(errStr).find();
                String firstError = firstErrorLine(errStr);
                update(jobId, JobManager.patch(
                        "status", "error",
                        "exitCode", null,
                        "isBotBlocked", isBot,
                        "error", isBot
                                ? "YouTube requires user session cookies or verification for this track in cloud environments. Please open Session & Cookie Settings to import browser cookies or auto-fetch a fresh session."
                                : (!firstError.isEmpty() ? firstError
                                        : "Audio conversion failed. Please try another track or format."),
                        "errorDetails", truncate(tail(errStr, 2000), 2000)));
            }
            Log.e(TAG, "conversion failed job=" + jobId, e);
        } finally {
            ScheduledFuture<?> future = watchdogFutures.remove(jobId);
            if (future != null) {
                future.cancel(false);
            }
            deleteRecursive(workDir);
            slotBusy.set(false);
            releaseWakeLock();
            ConversionForegroundService.stop(appContext);
        }
    }

    static boolean isSignInChallenge(String message) {
        return message != null && BOT_PATTERN.matcher(message).find();
    }

    private static String exceptionText(Throwable error) {
        StringBuilder out = new StringBuilder(String.valueOf(error));
        Throwable cause = error.getCause();
        while (cause != null) {
            out.append(" | ").append(cause);
            cause = cause.getCause();
        }
        return out.toString();
    }

    private void updateCoreOnce(String jobId) {
        update(jobId, JobManager.patch(
                "stageMessage",
                "YouTube refused the download. Updating the download engine and retrying..."));
        try {
            YoutubeDL.getInstance().updateYoutubeDL(
                    appContext, YoutubeDL.UpdateChannel._STABLE);
            File successStamp = new File(
                    new File(appContext.getFilesDir(), "data"), "yt-dlp-update-success.txt");
            try {
                JsonFiles.atomicWrite(successStamp, String.valueOf(System.currentTimeMillis()));
            } catch (Exception ignored) {
            }
            Log.w(TAG, "CORE_UPDATED_AFTER_REFUSAL version="
                    + YoutubeDL.getInstance().versionName(appContext));
        } catch (Exception e) {
            Log.w(TAG, "CORE_UPDATE_AFTER_REFUSAL_FAILED err=" + e);
        }
    }

    private void executeDownload(YoutubeDLRequest request, String jobId) throws Exception {
        YoutubeDL.getInstance().execute(request, jobId, (percent, downloaded, eta) -> {
            // Library reports -1 while total size is unknown; desktop
            // parses NN% from stdout and never goes negative.
            if (percent != null && percent >= 0) {
                int shown = Math.min(100, (int) Math.floor(percent));
                int calculated = Math.min(75, (int) Math.floor(percent * 0.75));
                update(jobId, JobManager.patch(
                        "status", "downloading",
                        "progress", calculated,
                        "stageMessage", "Downloading audio stream ("
                                + shown + "%)..."));
            }
            return kotlin.Unit.INSTANCE;
        });
    }

    private File downloadRaw(String jobId, String canonicalUrl, File workDir) throws Exception {
        YoutubeDLRequest request = new YoutubeDLRequest(canonicalUrl);
        request.addOption("--no-playlist");
        request.addOption("--newline");
        request.addOption("-f", "ba/b");
        request.addOption("-o", new File(workDir, jobId + ".%(ext)s").getAbsolutePath());
        String cookiesPath = cookieService.getCookiesPath();
        if (cookiesPath != null) {
            request.addOption("--cookies", cookiesPath);
        }
        try {
            executeDownload(request, jobId);
        } catch (Exception firstError) {
            boolean cancelled = false;
            try {
                checkCancelled(jobId);
            } catch (Exception cancelledError) {
                cancelled = true;
            }
            if (cancelled || !isSignInChallenge(exceptionText(firstError))) {
                throw firstError;
            }
            // YouTube refused this core mid-download. Refreshing the
            // engine and retrying once turns a dead-end error screen
            // into a self-healing conversion for non-technical users.
            updateCoreOnce(jobId);
            checkCancelled(jobId);
            executeDownload(request, jobId);
        }
        checkCancelled(jobId);
        File[] files = workDir.listFiles();
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                if (name.startsWith(jobId) && !name.endsWith(".part") && !name.endsWith(".ytdl")
                        && f.length() > 0) {
                    return f;
                }
            }
        }
        throw new Exception("ERROR: converted audio file was not found on disk");
    }

    private File ffmpegConvert(String jobId, File rawFile, File workDir, String format,
                               String bitrate, String targetExt, ConvertOptions options)
            throws Exception {
        File out = new File(workDir, "out." + targetExt);
        StringBuilder cmd = new StringBuilder();
        cmd.append("-y -i ").append(quote(rawFile.getAbsolutePath()));
        Double startSecs = parseTrimSeconds(options.trimStart, 0d);
        Double endSecs = parseTrimSeconds(options.trimEnd, null);
        if (startSecs != null && startSecs > 0) {
            cmd.append(" -ss ").append(formatSeconds(startSecs));
        }
        if (endSecs != null) {
            cmd.append(" -to ").append(formatSeconds(endSecs));
        }
        if (options.volumeBoost != 100) {
            cmd.append(" -af volume=").append(gainFilterValue(options.volumeBoost));
        }
        switch (targetExt) {
            case "mp3":
                String mp3Bitrate = bitrate.equals("native") ? "160k" : bitrate;
                cmd.append(" -c:a libmp3lame -b:a ").append(mp3Bitrate);
                break;
            case "flac":
                cmd.append(" -c:a flac");
                break;
            case "wav":
                cmd.append(" -c:a pcm_s16le");
                break;
            case "m4a":
                cmd.append(" -c:a aac -b:a 128k");
                break;
            case "opus":
            default:
                cmd.append(" -c:a libopus -b:a 160k");
                break;
        }
        cmd.append(' ').append(quote(out.getAbsolutePath()));
        FFmpegSession session = runFfmpeg(cmd.toString());
        if (!ReturnCode.isSuccess(session.getReturnCode())) {
            String output = session.getOutput() == null ? "" : session.getOutput();
            String firstError = firstErrorLine(output);
            throw new Exception(!firstError.isEmpty() ? firstError
                    : "ERROR: ffmpeg conversion failed (exit " + session.getReturnCode() + ")");
        }
        checkCancelled(jobId);
        return out;
    }

    private void ffmpegTag(File input, File cover, File out, String title, String artist)
            throws Exception {
        String safeTitle = sanitizeForCommand(title);
        String safeArtist = sanitizeForCommand(artist);
        StringBuilder cmd = new StringBuilder();
        cmd.append("-y -i ").append(quote(input.getAbsolutePath()));
        boolean hasCover = cover != null && cover.exists() && cover.length() > 0;
        if (hasCover) {
            cmd.append(" -i ").append(quote(cover.getAbsolutePath()));
            cmd.append(" -map 0 -map 1");
        } else {
            cmd.append(" -map 0");
        }
        cmd.append(" -c copy");
        if (hasCover) {
            cmd.append(" -id3v2_version 3 -disposition:v attached_pic");
        }
        cmd.append(" -metadata title=").append(quote(safeTitle));
        cmd.append(" -metadata artist=").append(quote(safeArtist));
        cmd.append(' ').append(quote(out.getAbsolutePath()));
        FFmpegSession session = runFfmpeg(cmd.toString());
        if (!ReturnCode.isSuccess(session.getReturnCode())) {
            String output = session.getOutput() == null ? "" : session.getOutput();
            throw new Exception(firstLine(firstErrorLine(output).isEmpty()
                    ? output : firstErrorLine(output)));
        }
    }

    private FFmpegSession runFfmpeg(String command) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<FFmpegSession> ref = new AtomicReference<>();
        FFmpegSession started = FFmpegKit.executeAsync(command, session -> {
            ref.set(session);
            latch.countDown();
        });
        if (started != null) {
            currentFfmpegSessionId = started.getSessionId();
        }
        if (!latch.await(CONVERSION_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            try {
                if (currentFfmpegSessionId >= 0) {
                    FFmpegKit.cancel(currentFfmpegSessionId);
                } else {
                    FFmpegKit.cancel();
                }
            } catch (Exception ignored) {
            }
            throw new Exception("ERROR: ffmpeg timed out");
        }
        FFmpegSession session = ref.get();
        currentFfmpegSessionId = -1;
        if (session == null) {
            throw new Exception("ERROR: ffmpeg produced no result");
        }
        return session;
    }

    private void finishConversion(String jobId, String canonicalUrl, String videoId,
                                  String format, String displayFileName,
                                  File stageFile, String targetExt, boolean tagged)
            throws Exception {
        String actualExt = extensionOf(stageFile.getName());
        if (actualExt.isEmpty()) {
            actualExt = targetExt;
        }
        String resolvedName = displayFileName.replaceFirst("(?i)\\.[a-z0-9]+$", "." + actualExt);
        String downloadsDir = settingsService.getDownloadsDir();
        String finalName = SafFiles.dedupeName(appContext, downloadsDir, resolvedName);
        String storedPath = SafFiles.copyIntoDownloads(appContext, downloadsDir, stageFile, finalName);
        long size = stageFile.length();
        long storedSize = SafFiles.storedSize(appContext, storedPath);
        if (storedSize >= 0) {
            size = storedSize;
        }

        JSONObject current = jobManager.getJob(jobId);
        String title = current.optString("title", "Track_" + videoId);
        String author = current.optString("author", "YouTube");
        String thumbnail = current.optString("thumbnail", "");
        long completedAt = System.currentTimeMillis();
        boolean previewEligible = actualExt.equals("opus") || actualExt.equals("m4a");
        String stageMessage = (format.equals("best") || format.equals("opus") || format.equals("m4a"))
                ? "Extracted " + (actualExt.equals("opus") ? "Opus" : "AAC") + " audio."
                : "Audio converted successfully!";

        JSONObject updates = JobManager.patch(
                "status", "completed",
                "progress", 100,
                "stageMessage", stageMessage,
                "format", actualExt,
                "outputFilePath", storedPath,
                "outputFileName", finalName,
                "fileSizeBytes", size,
                "streamUrl", "/api/stream/" + jobId + (previewEligible ? "?preview=mp3" : ""),
                "completedAt", completedAt);
        if (tagged) {
            JSONObject tags = new JSONObject();
            tags.put("title", title);
            tags.put("artist", author);
            updates.put("tags", tags);
        }
        update(jobId, updates);

        JSONObject record = new JSONObject();
        record.put("jobId", jobId);
        record.put("source", "conversion");
        record.put("videoId", videoId);
        record.put("title", title);
        record.put("author", author);
        record.put("thumbnail", thumbnail);
        record.put("sourceThumbnail", thumbnail);
        record.put("format", actualExt);
        record.put("fileName", finalName);
        record.put("filePath", storedPath);
        record.put("fileSizeBytes", size);
        record.put("completedAt", completedAt);
        record.put("hasCover", tagged);
        if (tagged) {
            JSONObject tags = new JSONObject();
            tags.put("title", title);
            tags.put("artist", author);
            record.put("tags", tags);
        }
        libraryStore.upsert(record);

        JSONObject history = new JSONObject();
        history.put("jobId", jobId);
        history.put("videoId", videoId);
        history.put("canonicalUrl", canonicalUrl);
        history.put("title", title);
        history.put("author", author);
        history.put("thumbnail", thumbnail);
        history.put("createdAt", current.optLong("createdAt", completedAt));
        history.put("completedAt", completedAt);
        historyStore.add(history);
    }

    private File downloadCover(File workDir, String thumbnailUrl) {
        if (thumbnailUrl == null || !thumbnailUrl.startsWith("http")) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(thumbnailUrl).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) {
                return null;
            }
            File cover = new File(workDir, "cover.jpg");
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(cover)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            return cover.length() > 0 ? cover : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private void update(String jobId, JSONObject updates) {
        JSONObject job = jobManager.updateJob(jobId, updates);
        if (job != null) {
            ConversionForegroundService.notifyProgress(appContext,
                    job.optString("title", "Converting"),
                    job.optString("stageMessage", ""),
                    job.optInt("progress", -1));
        }
    }

    private void checkCancelled(String jobId) throws Exception {
        if (cancelledJobs.contains(jobId)) {
            throw new Exception("Conversion cancelled by user");
        }
    }

    private void acquireWakeLock() {
        try {
            PowerManager manager =
                    (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
            if (manager != null) {
                wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytmc:conversion");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(CONVERSION_TIMEOUT_MS + 60000);
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
        wakeLock = null;
    }

    static boolean isTrimValue(String value, boolean allowInf) {
        if (value == null) {
            return true;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return true;
        }
        if (allowInf && trimmed.equals("inf")) {
            return true;
        }
        return trimmed.matches("^(\\d+:)?\\d{1,2}:\\d{2}(\\.\\d+)?$")
                || trimmed.matches("^\\d+(\\.\\d+)?$");
    }

    static Double parseTrimSeconds(String value, Double fallback) {
        if (value == null) {
            return fallback;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.equals("inf")) {
            return fallback;
        }
        try {
            if (!trimmed.contains(":")) {
                return Double.parseDouble(trimmed);
            }
            String[] parts = trimmed.split(":");
            double total = 0;
            for (String part : parts) {
                total = total * 60 + Double.parseDouble(part);
            }
            return total;
        } catch (Exception e) {
            return fallback;
        }
    }

    private String sanitizeFormat(String format) {
        if (format == null) {
            return "best";
        }
        switch (format) {
            case "best":
            case "opus":
            case "m4a":
            case "mp3":
            case "flac":
            case "wav":
                return format;
            default:
                return "best";
        }
    }

    private String sanitizeBitrate(String bitrate) {
        if (bitrate == null) {
            return "native";
        }
        switch (bitrate) {
            case "native":
            case "160k":
            case "128k":
            case "192k":
            case "256k":
            case "320k":
                return bitrate;
            default:
                return "native";
        }
    }

    private String targetExtension(String format, String actualExt) {
        switch (format) {
            case "mp3":
            case "flac":
            case "wav":
            case "opus":
            case "m4a":
                return format;
            case "best":
            default:
                return actualExt.isEmpty() ? "opus" : actualExt;
        }
    }

    static String buildDisplayFileName(String author, String title, String ext) {
        String a = sanitizeFilePart(author == null || author.isEmpty() ? "Unknown" : author);
        String t = sanitizeFilePart(title == null || title.isEmpty() ? "Unknown" : title);
        String base = a + " - " + t;
        if (base.length() > 180) {
            base = base.substring(0, 180).trim();
        }
        return base + "." + ext;
    }

    static String sanitizeFilePart(String value) {
        String cleaned = value.replaceAll("[<>:\"/\\\\|?*\\u0000-\\u001f]", " ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned.isEmpty() ? "Unknown" : cleaned;
    }

    private String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1
                ? name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
    }

    private String gainFilterValue(int volumeBoost) {
        double gain = volumeBoost / 100.0;
        if (gain == Math.floor(gain)) {
            return String.valueOf((int) gain);
        }
        return String.valueOf(gain);
    }

    private String formatSeconds(double seconds) {
        if (seconds == Math.floor(seconds)) {
            return String.valueOf((long) seconds);
        }
        return String.valueOf(seconds);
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

    private String firstErrorLine(String text) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\n")) {
            if (line.contains("ERROR:")) {
                return line.trim();
            }
        }
        return "";
    }

    private String firstLine(String text) {
        if (text == null || text.trim().isEmpty()) {
            return "unknown error";
        }
        return text.trim().split("\n")[0];
    }

    private String tail(String text, int maxLastChars) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLastChars
                ? text : text.substring(text.length() - maxLastChars);
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
