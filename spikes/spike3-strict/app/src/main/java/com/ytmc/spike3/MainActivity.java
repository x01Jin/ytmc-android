package com.ytmc.spike3;

import android.app.Activity;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * Spike 3: search, strict extract, guest cookie harvest, cookie download.
 * Cookie VALUES are never logged. Only cookie names and counts are logged.
 * Pass evidence:
 *   SEARCH_OK with entry count and titles (ytsearch flat playlist JSON)
 *   EXTRACT_OK with a title for the strict candidate URL in the URL box
 *   HARVEST_OK with cookie count and names, file written to cache/spike3
 *   DOWNLOAD_OK with a downloaded file listed under cache/spike3out
 */
public class MainActivity extends Activity {

    private static final String TAG = "Spike3Strict";
    private static final String DEFAULT_URL = "https://www.youtube.com/watch?v=dQw4w9WgXcQ";
    private static final String COOKIE_URL = "https://www.youtube.com";

    private EditText queryInput;
    private EditText urlInput;
    private TextView logView;
    private WebView webView;
    private boolean ytDlpReady = false;
    private boolean harvestDone = false;

    private final Function3<Float, Long, String, Unit> progressCallback = new Function3<Float, Long, String, Unit>() {
        @Override
        public Unit invoke(Float progress, Long etaInSeconds, String line) {
            log("progress " + progress + "% eta=" + etaInSeconds + "s | " + line);
            return Unit.INSTANCE;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        initYtDlp();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = 24;
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Spike 3: search, strict, cookies");
        title.setTextSize(18);
        root.addView(title);

        queryInput = new EditText(this);
        queryInput.setText("lofi beats");
        queryInput.setSingleLine(true);
        root.addView(queryInput);

        Button searchButton = new Button(this);
        searchButton.setText("Test 1: Search");
        searchButton.setOnClickListener(v -> runSearchTest());
        root.addView(searchButton);

        urlInput = new EditText(this);
        urlInput.setText(DEFAULT_URL);
        urlInput.setSingleLine(false);
        root.addView(urlInput);

        Button updateButton = new Button(this);
        updateButton.setText("Test 0: Update yt-dlp core (stable)");
        updateButton.setOnClickListener(v -> runUpdateTest());
        root.addView(updateButton);

        Button extractButton = new Button(this);
        extractButton.setText("Test 2: Extract strict candidate");
        extractButton.setOnClickListener(v -> runExtractTest());
        root.addView(extractButton);

        Button harvestButton = new Button(this);
        harvestButton.setText("Test 3: Harvest guest cookies");
        harvestButton.setOnClickListener(v -> runHarvestTest());
        root.addView(harvestButton);

        Button downloadButton = new Button(this);
        downloadButton.setText("Test 4: Download strict with cookies");
        downloadButton.setOnClickListener(v -> runCookieDownloadTest());
        root.addView(downloadButton);

        webView = new WebView(this);
        webView.setLayoutParams(new LinearLayout.LayoutParams(1, 1));
        root.addView(webView);

        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setMovementMethod(new ScrollingMovementMethod());
        logView.setTextIsSelectable(true);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void initYtDlp() {
        new Thread(() -> {
            try {
                YoutubeDL.getInstance().init(MainActivity.this);
                ytDlpReady = true;
                log("INIT_OK");
                log("VERSION: " + YoutubeDL.getInstance().versionName(MainActivity.this));
            } catch (Exception e) {
                log("INIT_FAIL: " + e);
                Log.e(TAG, "init failed", e);
            }
        }).start();
    }

    private void runUpdateTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet");
            return;
        }
        new Thread(() -> {
            try {
                log("UPDATE_START: version before=" + YoutubeDL.getInstance().versionName(MainActivity.this));
                var status = YoutubeDL.getInstance().updateYoutubeDL(
                        MainActivity.this, YoutubeDL.UpdateChannel._STABLE);
                log("UPDATE_RESULT: status=" + status
                        + " version after=" + YoutubeDL.getInstance().versionName(MainActivity.this));
                log("UPDATE_OK");
            } catch (Exception e) {
                log("UPDATE_FAIL: " + e);
                Log.e(TAG, "update failed", e);
            }
        }).start();
    }

    private void runSearchTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet");
            return;
        }
        String query = queryInput.getText().toString().trim();
        new Thread(() -> {
            try {
                String searchUrl = "ytsearch5:" + query;
                log("SEARCH_START: " + searchUrl);
                YoutubeDLRequest request = new YoutubeDLRequest(searchUrl);
                request.addOption("--flat-playlist");
                request.addOption("-J");
                var response = YoutubeDL.getInstance().execute(request, "spike3-search");
                String out = response.getOut();
                JSONObject root = new JSONObject(out);
                JSONArray entries = root.optJSONArray("entries");
                if (entries == null) {
                    log("SEARCH_FAIL_SHAPE: no entries array, head="
                            + out.substring(0, Math.min(300, out.length())));
                    return;
                }
                log("SEARCH_OK: count=" + entries.length());
                int shown = Math.min(3, entries.length());
                for (int i = 0; i < shown; i++) {
                    JSONObject e = entries.getJSONObject(i);
                    log("RESULT " + i + ": id=" + e.optString("id")
                            + " title=" + e.optString("title"));
                }
            } catch (Exception e) {
                log("SEARCH_FAIL: " + e);
                Log.e(TAG, "search failed", e);
            }
        }).start();
    }

    private void runExtractTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet");
            return;
        }
        String url = urlInput.getText().toString().trim();
        new Thread(() -> {
            try {
                log("EXTRACT_START: " + url);
                var info = YoutubeDL.getInstance().getInfo(url);
                log("EXTRACT_OK: title=" + info.getTitle());
            } catch (Exception e) {
                log("EXTRACT_FAIL: " + e);
                Log.e(TAG, "extract failed", e);
            }
        }).start();
    }

    private void runHarvestTest() {
        harvestDone = false;
        log("HARVEST_START: loading youtube.com in WebView");
        CookieManager.getInstance().setAcceptCookie(true);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (harvestDone) {
                    return;
                }
                harvestDone = true;
                new Thread(() -> writeCookiesFile()).start();
            }
        });
        webView.loadUrl(COOKIE_URL);
    }

    private void writeCookiesFile() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            String raw = cm.getCookie(COOKIE_URL);
            if (raw == null || raw.isEmpty()) {
                log("HARVEST_FAIL: CookieManager returned empty for " + COOKIE_URL);
                Log.e(TAG, "harvest empty");
                return;
            }
            List<String[]> pairs = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (String segment : raw.split(";")) {
                String s = segment.trim();
                int eq = s.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String name = s.substring(0, eq).trim();
                String value = s.substring(eq + 1).trim();
                String lower = name.toLowerCase();
                if (lower.equals("expires") || lower.equals("path") || lower.equals("domain")
                        || lower.equals("samesite") || lower.equals("max-age")) {
                    continue;
                }
                pairs.add(new String[]{name, value});
                names.add(name);
            }
            File dir = new File(getCacheDir(), "spike3");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File cookiesFile = new File(dir, "cookies.txt");
            try (FileWriter w = new FileWriter(cookiesFile)) {
                w.write("# Netscape HTTP Cookie File\n");
                for (String[] p : pairs) {
                    w.write(".youtube.com\tTRUE\t/\tFALSE\t1893456000\t" + p[0] + "\t" + p[1] + "\n");
                }
            }
            int shown = Math.min(15, names.size());
            log("HARVEST_OK: count=" + pairs.size()
                    + " bytes=" + cookiesFile.length()
                    + " names=" + names.subList(0, shown));
        } catch (Exception e) {
            log("HARVEST_FAIL: " + e);
            Log.e(TAG, "harvest failed", e);
        }
    }

    private void runCookieDownloadTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet");
            return;
        }
        File cookiesFile = new File(new File(getCacheDir(), "spike3"), "cookies.txt");
        if (!cookiesFile.exists() || cookiesFile.length() == 0) {
            log("COOKIE_FILE_MISSING: run Test 3 harvest first");
            return;
        }
        String url = urlInput.getText().toString().trim();
        new Thread(() -> {
            try {
                File outDir = new File(getCacheDir(), "spike3out");
                if (!outDir.exists()) {
                    outDir.mkdirs();
                }
                YoutubeDLRequest request = new YoutubeDLRequest(url);
                request.addOption("--no-playlist");
                request.addOption("--cookies", cookiesFile.getAbsolutePath());
                request.addOption("-f", "bestaudio");
                request.addOption("-o", outDir.getAbsolutePath() + "/%(title)s.%(ext)s");
                log("DOWNLOAD_START: " + url + " with cookies file bytes=" + cookiesFile.length());
                var response = YoutubeDL.getInstance().execute(request, "spike3-download", progressCallback);
                log("DOWNLOAD_DONE: out=" + response.getOut());
                File[] files = outDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        log("FILE: " + f.getName() + " bytes=" + f.length());
                    }
                    log("DOWNLOAD_OK: files listed above");
                } else {
                    log("DOWNLOAD_UNVERIFIED: output listing null");
                }
            } catch (Exception e) {
                log("DOWNLOAD_FAIL: " + e);
                Log.e(TAG, "cookie download failed", e);
            }
        }).start();
    }

    private void log(String message) {
        runOnUiThread(() -> {
            if (logView != null) {
                logView.append(message + "\n\n");
            }
            Log.d(TAG, message);
        });
    }
}
