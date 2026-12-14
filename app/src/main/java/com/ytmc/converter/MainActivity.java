package com.ytmc.converter;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONObject;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.ReturnCode;
import com.yausername.youtubedl_android.YoutubeDL;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Phase 3 shell: WebView hosting the bundled React UI, served by the
 * embedded loopback server together with the /api routes in ApiRouter.
 * Engine readiness mirrors desktop server.ts health shape.
 * Milestones are logged at warning level because this phone drops
 * debug-level logcat lines from apps.
 */
public class MainActivity extends Activity {

    private static final String TAG = "YtmcApp";

    private WebView webView;
    private LocalServer server;
    private ValueCallback<Uri[]> filePathCallback;

    private final String loopbackToken = UUID.randomUUID().toString();
    private volatile Boolean ytDlpReady = null;
    private volatile String ytDlpError = null;
    private volatile Boolean ffmpegReady = null;
    private volatile boolean libraryReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        createAppDataDirs();
        initYtDlp();
        initFfmpeg();

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        setContentView(webView);
        webView.addJavascriptInterface(new NativeBridge(), "ytmcNative");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback,
                    WebChromeClient.FileChooserParams fileChooserParams) {
                // Without this override the default client rejects every
                // <input type=file> (Add audio, cookie import, cover upload)
                // silently. Route it to the system document picker.
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(pickerType(fileChooserParams.getAcceptTypes()));
                if (fileChooserParams.getMode()
                        == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(intent, REQUEST_PICK_FILES);
                } catch (Exception e) {
                    Log.w(TAG, "file chooser failed: " + e);
                    MainActivity.this.filePathCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                boolean clipboard = false;
                for (String resource : request.getResources()) {
                    if (resource.contains("clipboard")) {
                        clipboard = true;
                    }
                }
                if (clipboard) {
                    request.grant(request.getResources());
                } else {
                    request.deny();
                }
            }
        });
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4302);
        }
        // Android 15 edge-to-edge is opted out in the manifest
        // (windowOptOutEdgeToEdgeEnforcement), so the platform reserves
        // the status and navigation bars and content starts below them
        // by guarantee. A WebView insets listener proved unreliable on
        // TECNO/HiOS (content still crowded the status icons).

        File dataDir = new File(getFilesDir(), "data");
        SettingsService settingsService = new SettingsService(
                dataDir, new File(getFilesDir(), "downloads"));
        HistoryStore historyStore = new HistoryStore(dataDir);
        CookieService cookieService = new CookieService(dataDir);
        MetadataService metadataService = new MetadataService(cookieService, () -> ytDlpReady);
        YouTubeService youTubeService = new YouTubeService(cookieService, () -> ytDlpReady);
        JobManager jobManager = new JobManager();
        LibraryStore libraryStore = new LibraryStore(dataDir);
        ConversionService conversionService = new ConversionService(
                getApplicationContext(), jobManager, settingsService, historyStore,
                libraryStore, cookieService, metadataService);
        LibraryService libraryService = new LibraryService(
                getApplicationContext(), settingsService, libraryStore, jobManager);
        UpdateService updateService = new UpdateService(getApplicationContext(), dataDir);
        ApiRouter apiRouter = new ApiRouter(this, settingsService, historyStore, cookieService,
                metadataService, youTubeService, new TagFetcherService(),
                jobManager, conversionService, libraryStore, libraryService, updateService);
        server = new LocalServer(this, this::buildHealthJson, apiRouter, () -> loopbackToken);
        try {
            int port = server.start();
            webView.loadUrl("http://127.0.0.1:" + port + "/");
        } catch (IOException e) {
            Log.e(TAG, "Local server failed to start", e);
        }
        new Thread(() -> updateService.checkOnLaunch()).start();
        new Thread(this::sweepStaleCache).start();
    }

    private static final int REQUEST_PICK_DIRECTORY = 4201;
    private static final int REQUEST_PICK_FILES = 4203;
    private static final String PREFS_NAME = "native_bridge";
    private static final String PREF_PICKED_TREE_URI = "picked_tree_uri";

    /**
     * Native capabilities the desktop build got from Electron or the
     * web platform APIs. WebView denies navigator.clipboard by default
     * and has no folder dialog, so clipboard and directory picking go
     * through Android framework APIs here instead.
     */
    public class NativeBridge {

        @JavascriptInterface
        public String pasteFromClipboard() {
            try {
                ClipboardManager manager =
                        (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (manager == null || !manager.hasPrimaryClip()) {
                    return "";
                }
                ClipData clip = manager.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) {
                    return "";
                }
                CharSequence text = clip.getItemAt(0).coerceToText(MainActivity.this);
                return text == null ? "" : text.toString();
            } catch (Exception e) {
                Log.w(TAG, "pasteFromClipboard failed: " + e);
                return "";
            }
        }

        @JavascriptInterface
        public boolean copyToClipboard(String text) {
            try {
                ClipboardManager manager =
                        (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (manager == null) {
                    return false;
                }
                manager.setPrimaryClip(ClipData.newPlainText("YTMC", text));
                return true;
            } catch (Exception e) {
                Log.w(TAG, "copyToClipboard failed: " + e);
                return false;
            }
        }

        @JavascriptInterface
        public boolean openUnknownSourcesSettings() {
            try {
                Intent intent = new Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                intent.setData(Uri.parse("package:" + getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return true;
            } catch (Exception e) {
                Log.w(TAG, "openUnknownSourcesSettings failed: " + e);
                return false;
            }
        }

        @JavascriptInterface
        public boolean openExternalUrl(String url) {
            if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
                return false;
            }
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return true;
            } catch (Exception e) {
                Log.w(TAG, "openExternalUrl failed: " + e);
                return false;
            }
        }

        @JavascriptInterface
        public void pickDirectory() {
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(intent, REQUEST_PICK_DIRECTORY);
            });
        }
    }

    private static String pickerType(String[] acceptTypes) {
        // File input accept lists mix MIME types and dot extensions
        // (for example ".mp3,.m4a,audio/*"). Intent.setType needs a
        // MIME type, so collapse audio lists to audio/* and pass the
        // first concrete non-audio MIME through; anything else stays
        // unfiltered rather than filtering on an extension string.
        if (acceptTypes == null || acceptTypes.length == 0) {
            return "*/*";
        }
        boolean audio = false;
        String firstMime = null;
        for (String acceptType : acceptTypes) {
            if (acceptType == null) {
                continue;
            }
            String value = acceptType.trim().toLowerCase(Locale.US);
            if (value.startsWith("audio/")) {
                audio = true;
            } else if (value.contains("/")) {
                if (firstMime == null && !"*/*".equals(value)) {
                    firstMime = value;
                }
            } else {
                switch (value) {
                    case ".mp3":
                    case ".m4a":
                    case ".flac":
                    case ".wav":
                    case ".opus":
                    case ".ogg":
                    case ".aac":
                    case ".wma":
                        audio = true;
                        break;
                    default:
                        break;
                }
            }
        }
        if (audio) {
            return "audio/*";
        }
        return firstMime != null ? firstMime : "*/*";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PICK_FILES) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && filePathCallback != null) {
                results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            }
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        if (requestCode != REQUEST_PICK_DIRECTORY || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri treeUri = data.getData();
        if (treeUri == null) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String previous = prefs.getString(PREF_PICKED_TREE_URI, null);
        if (previous != null && !previous.equals(treeUri.toString())) {
            try {
                getContentResolver().releasePersistableUriPermission(
                        Uri.parse(previous),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            Log.w(TAG, "takePersistableUriPermission failed: " + e);
        }
        prefs.edit().putString(PREF_PICKED_TREE_URI, treeUri.toString()).apply();
        Log.w(TAG, "DIR_PICKED_OK");
        if (webView != null) {
            String js = "window.__ytmcPickedDirectory && window.__ytmcPickedDirectory("
                    + JSONObject.quote(treeUri.toString()) + ")";
            webView.evaluateJavascript(js, null);
        }
    }

    private void createAppDataDirs() {
        File dataDir = new File(getFilesDir(), "data");
        File downloadsDir = new File(getFilesDir(), "downloads");
        boolean okData = dataDir.mkdirs() || dataDir.exists();
        boolean okDownloads = downloadsDir.mkdirs() || downloadsDir.exists();
        libraryReady = okData && okDownloads;
        Log.w(TAG, "DIRS_READY data=" + okData + " downloads=" + okDownloads
                + " filesDir=" + getFilesDir().getAbsolutePath());
    }

    static boolean shouldAttemptCoreUpdate(long nowMs, long lastAttemptMs, long lastSuccessMs) {
        if (lastSuccessMs > 0 && nowMs - lastSuccessMs < 86400000L) {
            return false;
        }
        return lastAttemptMs <= 0 || nowMs - lastAttemptMs >= 3600000L;
    }

    private static long readStampMs(File stamp) {
        String raw = JsonFiles.readIfExists(stamp);
        if (raw == null) {
            return 0;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static void writeStampMs(File stamp, long valueMs) {
        try (java.io.FileWriter w = new java.io.FileWriter(stamp, false)) {
            w.write(String.valueOf(valueMs));
        } catch (Exception ignored) {
        }
    }

    private void initYtDlp() {
        new Thread(() -> {
            try {
                YoutubeDL.getInstance().init(MainActivity.this);
                String version = YoutubeDL.getInstance().versionName(MainActivity.this);
                ytDlpReady = true;
                ytDlpError = null;
                Log.w(TAG, "YTDLP_READY version=" + version);
                // Bundled core is old at first install and YouTube refuses
                // it (Spike 1). Refresh to the latest stable in the
                // background so extract/search/download work without a
                // manual step. Readiness stays true from init success.
                // versionName stays null while the library unpacks its
                // Python runtime at first init; updating during that
                // window fails instantly (observed on TECNO LI9). Wait
                // until the version settles, then update.
                for (int wait = 0; wait < 15; wait++) {
                    String settled = YoutubeDL.getInstance().versionName(MainActivity.this);
                    if (settled != null) {
                        Log.w(TAG, "YTDLP_VERSION_SETTLED version=" + settled);
                        break;
                    }
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                // GitHub rate-limits unauthenticated callers per IP
                // (observed: releases/latest returns 403 under quota).
                // Success and attempt stamps are separate: a success
                // throttles for 24h, a failure only for 1h, so a stale
                // core recovers the same day instead of hiding behind
                // one failed attempt. See shouldAttemptCoreUpdate.
                File dataDir = new File(getFilesDir(), "data");
                File attemptStamp = new File(dataDir, "yt-dlp-update-check.txt");
                File successStamp = new File(dataDir, "yt-dlp-update-success.txt");
                long lastAttempt = readStampMs(attemptStamp);
                long lastSuccess = readStampMs(successStamp);
                long nowMs = System.currentTimeMillis();
                if (!shouldAttemptCoreUpdate(nowMs, lastAttempt, lastSuccess)) {
                    Log.w(TAG, "YTDLP_UPDATE_SKIPPED attemptAgeMs=" + (nowMs - lastAttempt)
                            + " successAgeMs=" + (nowMs - lastSuccess));
                } else {
                    writeStampMs(attemptStamp, nowMs);
                    try {
                        Object status = YoutubeDL.getInstance().updateYoutubeDL(
                                MainActivity.this, YoutubeDL.UpdateChannel._STABLE);
                        writeStampMs(successStamp, System.currentTimeMillis());
                        Log.w(TAG, "YTDLP_UPDATE status=" + status
                                + " version=" + YoutubeDL.getInstance().versionName(MainActivity.this));
                    } catch (Exception updateError) {
                        Log.e(TAG, "YTDLP_UPDATE_FAILED", updateError);
                    }
                }
            } catch (Exception e) {
                ytDlpReady = false;
                ytDlpError = e.toString();
                Log.e(TAG, "YTDLP_FAIL", e);
            }
        }).start();
    }

    private void sweepStaleCache() {
        try {
            long cutoffMs = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
            int[] counts = new int[1];
            long[] freed = new long[1];
            sweepDir(getCacheDir(), cutoffMs, counts, freed);
            Log.w(TAG, "CACHE_SWEEP deleted=" + counts[0] + " freedBytes=" + freed[0]);
        } catch (Exception e) {
            Log.w(TAG, "CACHE_SWEEP_FAILED err=" + e);
        }
    }

    private void sweepDir(File dir, long cutoffMs, int[] counts, long[] freed) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                // The update directory is owned by UpdateService,
                // which sweeps it on download start and reconcile.
                if ("update".equals(child.getName())) {
                    continue;
                }
                sweepDir(child, cutoffMs, counts, freed);
                File[] remaining = child.listFiles();
                if (remaining != null && remaining.length == 0) {
                    //noinspection ResultOfMethodCallIgnored
                    child.delete();
                }
            } else if (child.lastModified() < cutoffMs) {
                long length = child.length();
                if (child.delete()) {
                    counts[0]++;
                    freed[0] += length;
                }
            }
        }
    }

    private void initFfmpeg() {
        try {
            FFmpegKit.executeAsync("-version", session -> {
                boolean ok = ReturnCode.isSuccess(session.getReturnCode());
                String out = session.getOutput() == null ? "" : session.getOutput();
                String first = out.isEmpty() ? "(empty)" : out.split("\n")[0];
                ffmpegReady = ok;
                Log.w(TAG, "FFMPEG_PROBE success=" + ok + " first=" + first);
            });
        } catch (Exception e) {
            ffmpegReady = false;
            Log.e(TAG, "FFMPEG_PROBE_FAIL", e);
        }
    }

    private String buildHealthJson() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        StringBuilder sb = new StringBuilder();
        sb.append("{\"status\":\"ok\",\"time\":\"").append(fmt.format(new Date())).append("\"");
        sb.append(",\"loopbackToken\":\"").append(loopbackToken).append("\"");
        sb.append(",\"readiness\":{");
        sb.append("\"ytDlp\":").append(jsonBool(ytDlpReady));
        sb.append(",\"ytDlpError\":").append(jsonStringOrNull(ytDlpError));
        sb.append(",\"ffmpeg\":").append(jsonBool(ffmpegReady));
        sb.append(",\"pot\":null");
        sb.append(",\"library\":").append(libraryReady);
        sb.append("}}");
        return sb.toString();
    }

    private String jsonBool(Boolean value) {
        return value == null ? "null" : value.toString();
    }

    private String jsonStringOrNull(String value) {
        if (value == null) {
            return "null";
        }
        String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"");
        return "\"" + escaped + "\"";
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (server != null) {
            server.stop();
        }
        if (webView != null) {
            webView.removeJavascriptInterface("ytmcNative");
            webView.destroy();
        }
        super.onDestroy();
    }
}
