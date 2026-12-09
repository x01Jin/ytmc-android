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
 * Phase 2 shell: WebView hosting the bundled React UI, served by the
 * embedded loopback server together with /api/health. Engine readiness
 * mirrors desktop server.ts health shape:
 * {status, time, loopbackToken, readiness:{ytDlp, ytDlpError, ffmpeg,
 * pot, library}}. Phase 2 reports pot=null (not yet probed on device).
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

        server = new LocalServer(this, this::buildHealthJson);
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
