package com.ytmc.converter;

import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * App self-update detection against public GitHub releases.
 * Unauthenticated API calls are rate-limited per IP (observed with
 * yt-dlp updates on this network), so checks are throttled to one
 * successful check per 24 hours, mirroring the yt-dlp core updater.
 * Downloads go through the system DownloadManager into the public
 * Downloads folder; its completion notification opens the Android
 * installer, which is the seamless in-place update path available
 * to a sideloaded APK (signing must stay consistent across releases
 * for the installer to accept the update).
 */
public class UpdateService {

    private static final String TAG = "YtmcUpdate";
    private static final String REPO = "x01Jin/ytmc-android";
    private static final String LATEST_URL =
            "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final long CHECK_INTERVAL_MS = 86400000L;
    private static final int NOTIFICATION_ID = 4303;
    private static final String CHANNEL_ID = "app_updates";

    private final Context appContext;
    private final File stateFile;
    private JSONObject cachedState;

    public UpdateService(Context appContext, File dataDir) {
        this.appContext = appContext;
        this.stateFile = new File(dataDir, "app-update.json");
    }

    public synchronized JSONObject status(boolean force) {
        JSONObject state = loadState();
        long lastChecked = state.optLong("lastCheckedAt", 0);
        long now = System.currentTimeMillis();
        if (!force && lastChecked > 0 && now - lastChecked < CHECK_INTERVAL_MS
                && state.has("latestVersion")) {
            return buildStatus(state, null);
        }
        try {
            JSONObject release = fetchLatestRelease();
            String tag = release.optString("tag_name", "");
            String apkUrl = "";
            String apkName = "";
            JSONArray assets = release.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) {
                        continue;
                    }
                    String name = asset.optString("name", "");
                    if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                        apkName = name;
                        apkUrl = asset.optString("browser_download_url", "");
                        break;
                    }
                }
            }
            state.put("latestVersion", stripV(tag));
            state.put("latestTag", tag);
            state.put("releaseUrl", release.optString("html_url", ""));
            state.put("apkUrl", apkUrl);
            state.put("apkName", apkName);
            state.put("lastCheckedAt", now);
            saveState(state);
            return buildStatus(state, null);
        } catch (Exception e) {
            return buildStatus(state, e.getMessage());
        }
    }

    public long download() throws Exception {
        JSONObject state = loadState();
        String apkUrl = state.optString("apkUrl", "");
        if (apkUrl.isEmpty()) {
            throw new Exception(
                    "No update APK is available yet. Check again after a release is published.");
        }
        String apkName = state.optString("apkName", "ytmc-update.apk");
        String base = apkName.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        if (base.isEmpty()) {
            base = "ytmc-update.apk";
        }
        DownloadManager manager = (DownloadManager)
                appContext.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) {
            throw new Exception("Download manager is unavailable on this device.");
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apkUrl));
        request.setTitle("YTMC update " + state.optString("latestVersion", ""));
        request.setDescription(base);
        request.setMimeType("application/vnd.android.package-archive");
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, base);
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setAllowedNetworkTypes(
                DownloadManager.Request.NETWORK_MOBILE
                        | DownloadManager.Request.NETWORK_WIFI);
        return manager.enqueue(request);
    }

    public void checkOnLaunch() {
        try {
            JSONObject state = loadState();
            long lastChecked = state.optLong("lastCheckedAt", 0);
            long now = System.currentTimeMillis();
            boolean fresh = lastChecked == 0 || now - lastChecked >= CHECK_INTERVAL_MS;
            JSONObject status = status(false);
            Log.w(TAG, "APP_UPDATE_CHECKED current=" + status.optString("currentVersion")
                    + " latest=" + status.optString("latestVersion", "")
                    + " available=" + status.optBoolean("updateAvailable", false)
                    + " error=" + status.optString("error", ""));
            if (fresh && status.optBoolean("updateAvailable", false)) {
                notifyUpdateAvailable(status);
            }
        } catch (Exception e) {
            Log.w(TAG, "APP_UPDATE_CHECK_FAILED err=" + e);
        }
    }

    private void notifyUpdateAvailable(JSONObject status) {
        try {
            NotificationManager manager = (NotificationManager)
                    appContext.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT);
                manager.createNotificationChannel(channel);
            }
            String releaseUrl = status.optString("releaseUrl", "");
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl));
            PendingIntent pending = PendingIntent.getActivity(
                    appContext, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder builder = new NotificationCompat.Builder(
                    appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("YTMC update available")
                    .setContentText("Version " + status.optString("latestVersion", "")
                            + " is ready. Open Settings, Updates, to download it.")
                    .setContentIntent(pending)
                    .setAutoCancel(true);
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (Exception e) {
            Log.w(TAG, "APP_UPDATE_NOTIFY_FAILED err=" + e);
        }
    }

    private JSONObject buildStatus(JSONObject state, String error) {
        JSONObject out = new JSONObject();
        try {
            String current = currentVersion();
            String latest = state.optString("latestVersion", "");
            out.put("currentVersion", current);
            out.put("latestVersion", latest.isEmpty() ? JSONObject.NULL : latest);
            out.put("updateAvailable",
                    !latest.isEmpty() && compareVersions(latest, current) > 0);
            out.put("releaseUrl", state.optString("releaseUrl", ""));
            out.put("apkUrl", state.optString("apkUrl", ""));
            out.put("apkName", state.optString("apkName", ""));
            out.put("lastCheckedAt", state.optLong("lastCheckedAt", 0));
            if (error != null && !error.isEmpty()) {
                out.put("error", error);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private String currentVersion() {
        try {
            PackageInfo info = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0);
            return info.versionName == null ? "0.1.0" : info.versionName;
        } catch (Exception e) {
            return "0.1.0";
        }
    }

    static int compareVersions(String left, String right) {
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int av = i < a.length ? numericPart(a[i]) : 0;
            int bv = i < b.length ? numericPart(b[i]) : 0;
            if (av != bv) {
                return av > bv ? 1 : -1;
            }
        }
        return 0;
    }

    private static int numericPart(String part) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
        }
        if (digits.length() == 0) {
            return 0;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String stripV(String tag) {
        if (tag == null) {
            return "";
        }
        String trimmed = tag.trim();
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            return trimmed.substring(1);
        }
        return trimmed;
    }

    private JSONObject fetchLatestRelease() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(LATEST_URL).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "YTMC-Android");
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = "";
            if (in != null) {
                try (InputStream stream = in) {
                    body = new String(JsonFiles.readAllBytes(stream), StandardCharsets.UTF_8);
                }
            }
            if (code < 200 || code >= 300) {
                throw new Exception("GitHub returned HTTP " + code);
            }
            return new JSONObject(body);
        } finally {
            conn.disconnect();
        }
    }

    private synchronized JSONObject loadState() {
        if (cachedState != null) {
            return cachedState;
        }
        JSONObject state = new JSONObject();
        try {
            String raw = JsonFiles.readIfExists(stateFile);
            if (raw != null && !raw.trim().isEmpty()) {
                state = new JSONObject(raw);
            }
        } catch (Exception ignored) {
        }
        cachedState = state;
        return state;
    }

    private void saveState(JSONObject state) {
        cachedState = state;
        try {
            File tmp = new File(stateFile.getParentFile(), stateFile.getName() + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(state.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(stateFile)) {
                try (OutputStream out = new FileOutputStream(stateFile)) {
                    out.write(state.toString().getBytes(StandardCharsets.UTF_8));
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception e) {
            Log.w(TAG, "APP_UPDATE_STATE_SAVE_FAILED err=" + e);
        }
    }
}
