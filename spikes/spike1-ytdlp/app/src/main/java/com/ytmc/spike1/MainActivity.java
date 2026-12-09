package com.ytmc.spike1;

import android.app.Activity;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * Spike 1 test harness, iteration 2.
 * Uses only calls documented in the io.github.junkfood02.youtubedl-android
 * README and its sample app:
 *   YoutubeDL.getInstance().init(context)
 *   YoutubeDL.getInstance().versionName(context)
 *   YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel._STABLE)
 *   YoutubeDL.getInstance().getInfo(url) -> title via getTitle()
 *   YoutubeDL.getInstance().execute(request, processId, callback)
 *   response.getOut()
 * Iteration 1 on TECNO LI9: bundled yt-dlp 2025.11.12 downloaded nothing,
 * YouTube returned HTTP 403 with SABR streaming enforcement. Iteration 2
 * adds the in-app core update (Test 0) before extract and download.
 */
public class MainActivity extends Activity {

    private static final String TAG = "Spike1YtDlp";
    private static final String DEFAULT_URL = "https://www.youtube.com/watch?v=aqz-KE-bpKQ";

    private EditText urlInput;
    private TextView logView;
    private boolean ytDlpReady = false;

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
        title.setText("Spike 1: yt-dlp on-device test");
        title.setTextSize(18);
        root.addView(title);

        urlInput = new EditText(this);
        urlInput.setText(DEFAULT_URL);
        urlInput.setSingleLine(false);
        root.addView(urlInput);

        Button updateButton = new Button(this);
        updateButton.setText("Test 0: Update yt-dlp core (stable)");
        updateButton.setOnClickListener(v -> runUpdateTest());
        root.addView(updateButton);

        Button extractButton = new Button(this);
        extractButton.setText("Test 1: Extract info");
        extractButton.setOnClickListener(v -> runExtractTest());
        root.addView(extractButton);

        Button downloadButton = new Button(this);
        downloadButton.setText("Test 2: Download best audio");
        downloadButton.setOnClickListener(v -> runDownloadTest());
        root.addView(downloadButton);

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
                log("INIT_OK: YoutubeDL.getInstance().init completed");
                log("VERSION: " + YoutubeDL.getInstance().versionName(MainActivity.this));
            } catch (Exception e) {
                log("INIT_FAIL: " + e);
                Log.e(TAG, "init failed", e);
            }
        }).start();
    }

    private void runUpdateTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet, wait a moment and retry");
            return;
        }
        new Thread(() -> {
            try {
                log("UPDATE_START: version before=" + YoutubeDL.getInstance().versionName(MainActivity.this));
                var status = YoutubeDL.getInstance().updateYoutubeDL(
                        MainActivity.this, YoutubeDL.UpdateChannel._STABLE);
                log("UPDATE_RESULT: status=" + status
                        + " version after=" + YoutubeDL.getInstance().versionName(MainActivity.this));
                log("UPDATE_OK: now rerun Test 1 and Test 2");
            } catch (Exception e) {
                log("UPDATE_FAIL: " + e);
                Log.e(TAG, "update failed", e);
            }
        }).start();
    }

    private void runExtractTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet, wait a moment and retry");
            return;
        }
        String url = urlInput.getText().toString().trim();
        new Thread(() -> {
            try {
                log("EXTRACT_START: " + url);
                var info = YoutubeDL.getInstance().getInfo(url);
                log("EXTRACT_OK: title=" + info.getTitle()
                        + " | type=" + info.getClass().getSimpleName());
            } catch (Exception e) {
                log("EXTRACT_FAIL: " + e);
                Log.e(TAG, "extract failed", e);
            }
        }).start();
    }

    private void runDownloadTest() {
        if (!ytDlpReady) {
            log("NOT_READY: init not finished yet, wait a moment and retry");
            return;
        }
        String url = urlInput.getText().toString().trim();
        new Thread(() -> {
            try {
                File outDir = new File(getCacheDir(), "spike1");
                if (!outDir.exists()) {
                    outDir.mkdirs();
                }
                YoutubeDLRequest request = new YoutubeDLRequest(url);
                request.addOption("--no-playlist");
                request.addOption("-f", "bestaudio");
                request.addOption("-o", outDir.getAbsolutePath() + "/%(title)s.%(ext)s");

                log("DOWNLOAD_START: " + url + " -> " + outDir.getAbsolutePath());
                var response = YoutubeDL.getInstance().execute(request, "spike1-download", progressCallback);
                log("DOWNLOAD_DONE: out=" + response.getOut());

                File[] files = outDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        log("FILE: " + f.getName() + " bytes=" + f.length());
                    }
                    log("DOWNLOAD_OK: files listed above");
                } else {
                    log("DOWNLOAD_UNVERIFIED: output folder listing was null");
                }
            } catch (Exception e) {
                log("DOWNLOAD_FAIL: " + e);
                Log.e(TAG, "download failed", e);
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
