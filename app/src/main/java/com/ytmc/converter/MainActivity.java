package com.ytmc.converter;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.webkit.WebSettings;
import android.webkit.WebView;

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

        File dataDir = new File(getFilesDir(), "data");
        SettingsService settingsService = new SettingsService(
                dataDir, new File(getFilesDir(), "downloads"));
        HistoryStore historyStore = new HistoryStore(dataDir);
        CookieService cookieService = new CookieService(dataDir);
        MetadataService metadataService = new MetadataService(cookieService, () -> ytDlpReady);
        YouTubeService youTubeService = new YouTubeService(cookieService, () -> ytDlpReady);
        ApiRouter apiRouter = new ApiRouter(settingsService, historyStore, cookieService,
                metadataService, youTubeService, new TagFetcherService());
        server = new LocalServer(this, this::buildHealthJson, apiRouter, () -> loopbackToken);
        try {
            int port = server.start();
            webView.loadUrl("http://127.0.0.1:" + port + "/");
        } catch (IOException e) {
            Log.e(TAG, "Local server failed to start", e);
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
                for (int attempt = 1; attempt <= 3; attempt++) {
                    try {
                        Object status = YoutubeDL.getInstance().updateYoutubeDL(
                                MainActivity.this, YoutubeDL.UpdateChannel._STABLE);
                        Log.w(TAG, "YTDLP_UPDATE attempt=" + attempt + " status=" + status
                                + " version=" + YoutubeDL.getInstance().versionName(MainActivity.this));
                        break;
                    } catch (Exception updateError) {
                        Log.w(TAG, "YTDLP_UPDATE_FAILED attempt=" + attempt + ": " + updateError);
                        if (attempt < 3) {
                            try {
                                Thread.sleep(3000);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                ytDlpReady = false;
                ytDlpError = e.toString();
                Log.e(TAG, "YTDLP_FAIL", e);
            }
        }).start();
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
            webView.destroy();
        }
        super.onDestroy();
    }
}
