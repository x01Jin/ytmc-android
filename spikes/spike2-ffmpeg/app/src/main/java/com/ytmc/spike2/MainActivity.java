package com.ytmc.spike2;

import android.app.Activity;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;

/**
 * Spike 2 test harness: Android ffmpeg via dev.ffmpegkit-maintained
 * ffmpeg-kit-full 8.1.7 (same com.arthenica.ffmpegkit API as upstream).
 * Tests:
 *   A encoder inventory (libmp3lame, libopus, aac, flac, pcm_s16le)
 *   B generate tone, volume gain 1.25, cover art, ID3 tags -> mp3
 *   C convert generated mp3 -> flac
 *   D ffprobe the mp3 (format tags must show title/artist/album)
 * Pass evidence lines: ENCODER ...=found, CONVERT_OK with byte count,
 * FLAC_OK with byte count, PROBE_OK with tag output.
 */
public class MainActivity extends Activity {

    private static final String TAG = "Spike2FFmpeg";

    private TextView logView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        log("READY: tap Test A first");
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = 24;
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Spike 2: ffmpeg on-device test");
        title.setTextSize(18);
        root.addView(title);

        Button a = new Button(this);
        a.setText("Test A: Encoder inventory");
        a.setOnClickListener(v -> runEncoderInventory());
        root.addView(a);

        Button b = new Button(this);
        b.setText("Test B: Generate tagged MP3 with gain and cover");
        b.setOnClickListener(v -> runGenerateTaggedMp3());
        root.addView(b);

        Button c = new Button(this);
        c.setText("Test C: Convert MP3 to FLAC");
        c.setOnClickListener(v -> runConvertFlac());
        root.addView(c);

        Button d = new Button(this);
        d.setText("Test D: Probe MP3 tags");
        d.setOnClickListener(v -> runProbe());
        root.addView(d);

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

    private File outDir() {
        File dir = new File(getCacheDir(), "spike2");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private String firstLine(String output) {
        if (output == null || output.isEmpty()) {
            return "(empty)";
        }
        int nl = output.indexOf('\n');
        return nl >= 0 ? output.substring(0, nl) : output;
    }

    private void runEncoderInventory() {
        log("ENCODERS_START");
        FFmpegKit.executeAsync("-hide_banner -encoders", session -> {
            String out = session.getOutput() == null ? "" : session.getOutput();
            boolean ok = ReturnCode.isSuccess(session.getReturnCode());
            log("ENCODERS_RESULT: success=" + ok + " first=" + firstLine(out));
            String[] wanted = {"libmp3lame", "libopus", "aac", "flac", "pcm_s16le", "mjpeg"};
            for (String name : wanted) {
                log("ENCODER " + name + "=" + (out.contains(name) ? "found" : "MISSING"));
            }
            if (ok) {
                log("ENCODERS_OK");
            }
        });
    }

    private void runGenerateTaggedMp3() {
        File out = new File(outDir(), "tone.mp3");
        String cmd = "-y"
                + " -f lavfi -i sine=frequency=440:duration=3"
                + " -f lavfi -i color=c=red:s=256x256:d=3"
                + " -filter_complex \"[0:a]volume=1.25[a]\""
                + " -map \"[a]\" -map 1:v"
                + " -c:a libmp3lame -b:a 128k"
                + " -c:v mjpeg -id3v2_version 3"
                + " -metadata title=Spike2Tone"
                + " -metadata artist=YTMC"
                + " -metadata album=SpikeAlbum"
                + " -disposition:v attached_pic"
                + " " + out.getAbsolutePath();
        log("CONVERT_START: " + out.getAbsolutePath());
        FFmpegKit.executeAsync(cmd, session -> {
            boolean ok = ReturnCode.isSuccess(session.getReturnCode());
            String output = session.getOutput() == null ? "" : session.getOutput();
            log("CONVERT_RESULT: success=" + ok + " rc=" + session.getReturnCode());
            if (ok && out.exists()) {
                log("CONVERT_OK: bytes=" + out.length());
            } else {
                log("CONVERT_FAIL: tail=" + tail(output));
                Log.e(TAG, "convert failed rc=" + session.getReturnCode());
            }
        });
    }

    private void runConvertFlac() {
        File mp3 = new File(outDir(), "tone.mp3");
        File flac = new File(outDir(), "tone.flac");
        if (!mp3.exists()) {
            log("FLAC_SKIP: run Test B first, tone.mp3 missing");
            return;
        }
        String cmd = "-y -i " + mp3.getAbsolutePath() + " -c:a flac " + flac.getAbsolutePath();
        log("FLAC_START: " + flac.getAbsolutePath());
        FFmpegKit.executeAsync(cmd, session -> {
            boolean ok = ReturnCode.isSuccess(session.getReturnCode());
            if (ok && flac.exists()) {
                log("FLAC_OK: bytes=" + flac.length());
            } else {
                log("FLAC_FAIL: rc=" + session.getReturnCode()
                        + " tail=" + tail(session.getOutput()));
                Log.e(TAG, "flac convert failed rc=" + session.getReturnCode());
            }
        });
    }

    private void runProbe() {
        File mp3 = new File(outDir(), "tone.mp3");
        if (!mp3.exists()) {
            log("PROBE_SKIP: run Test B first, tone.mp3 missing");
            return;
        }
        log("PROBE_START: " + mp3.getAbsolutePath());
        FFprobeKit.executeAsync("-show_format " + mp3.getAbsolutePath(), session -> {
            boolean ok = ReturnCode.isSuccess(session.getReturnCode());
            String output = session.getOutput() == null ? "" : session.getOutput();
            log("PROBE_RESULT: success=" + ok);
            log("PROBE_OUTPUT_BEGIN");
            log(output);
            log("PROBE_OUTPUT_END");
            if (ok) {
                log("PROBE_OK");
            }
        });
    }

    private String tail(String output) {
        if (output == null || output.isEmpty()) {
            return "(empty)";
        }
        int from = Math.max(0, output.length() - 400);
        return output.substring(from).replace('\n', ' ');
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
