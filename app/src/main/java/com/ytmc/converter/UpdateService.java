package com.ytmc.converter;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * App self-update against public GitHub releases, in-app end to end:
 * check (throttled, launch + manual), stream the matching APK with
 * progress into cache, verify SHA-256, then install through a
 * PackageInstaller session. The system confirmation dialog remains
 * the only user touch, by Android design.
 *
 * Signing must stay consistent across releases for the installer to
 * accept an update in place; CI signs with the permanent keystore
 * secret when present.
 */
public class UpdateService {

    private static final String TAG = "YtmcUpdate";
    private static final String REPO = "x01Jin/ytmc-android";
    private static final String LATEST_URL =
            "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final long CHECK_INTERVAL_MS = 86400000L;
    private static final int NOTIFICATION_ID = 4303;
    private static final int DOWNLOAD_NOTIFICATION_ID = 4304;
    private static final String CHANNEL_ID = "app_updates";

    private static final String STATE_IDLE = "idle";
    private static final String STATE_DOWNLOADING = "downloading";
    private static final String STATE_VERIFYING = "verifying";
    private static final String STATE_DOWNLOADED = "downloaded";
    private static final String STATE_INSTALLING = "installing";
    private static final String STATE_INSTALLED = "installed";
    private static final String STATE_ERROR = "error";

    private final Context appContext;
    private final File dataDir;
    private final File stateFile;

    private volatile String downloadState = STATE_IDLE;
    private volatile long downloadBytes = 0;
    private volatile long downloadTotalBytes = 0;
    private volatile String downloadError = "";
    private volatile boolean downloadCancelled = false;
    private volatile HttpURLConnection activeConnection;

    public UpdateService(Context appContext, File dataDir) {
        this.appContext = appContext;
        this.dataDir = dataDir;
        this.stateFile = new File(dataDir, "app-update.json");
        JSONObject persisted = readStateFile(stateFile);
        String persistedState = persisted.optString("downloadState", STATE_IDLE);
        String path = persisted.optString("downloadedPath", "");
        if (STATE_DOWNLOADED.equals(persistedState) && !path.isEmpty()
                && new File(path).exists()) {
            downloadState = STATE_DOWNLOADED;
        }
    }

    public synchronized JSONObject status(boolean force) {
        JSONObject state = readStateFile(stateFile);
        long lastChecked = state.optLong("lastCheckedAt", 0);
        long now = System.currentTimeMillis();
        if (force || lastChecked == 0 || now - lastChecked >= CHECK_INTERVAL_MS
                || !state.has("latestVersion")) {
            try {
                JSONObject release = fetchLatestRelease();
                String tag = release.optString("tag_name", "");
                String abi = Build.SUPPORTED_ABIS.length > 0
                        ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
                JSONObject asset = selectAsset(release.optJSONArray("assets"), abi);
                state.put("latestVersion", stripV(tag));
                state.put("latestTag", tag);
                state.put("releaseUrl", release.optString("html_url", ""));
                state.put("apkUrl", asset == null ? "" : asset.optString("browser_download_url", ""));
                state.put("apkName", asset == null ? "" : asset.optString("name", ""));
                state.put("apkDigest", asset == null ? "" : asset.optString("digest", ""));
                state.put("apkSizeBytes", asset == null ? 0 : asset.optLong("size", 0));
                state.put("lastCheckedAt", now);
                state.remove("checkError");
                writeStateFile(stateFile, state);
            } catch (Exception e) {
                try {
                    state.put("checkError", String.valueOf(e.getMessage()));
                    writeStateFile(stateFile, state);
                } catch (Exception ignored) {
                }
            }
        }
        return buildStatus(state);
    }

    public synchronized boolean startDownload() {
        if (STATE_DOWNLOADING.equals(downloadState)) {
            return false;
        }
        JSONObject state = readStateFile(stateFile);
        String apkUrl = state.optString("apkUrl", "");
        String apkName = state.optString("apkName", "");
        if (apkUrl.isEmpty()) {
            downloadError = "No update APK is available yet. Check again after a release is published.";
            downloadState = STATE_ERROR;
            return false;
        }
        downloadState = STATE_DOWNLOADING;
        downloadBytes = 0;
        downloadTotalBytes = state.optLong("apkSizeBytes", 0);
        downloadError = "";
        downloadCancelled = false;
        File updateDir = new File(appContext.getCacheDir(), "update");
        File[] staleApks = updateDir.listFiles();
        if (staleApks != null) {
            for (File stale : staleApks) {
                if (stale.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    stale.delete();
                }
            }
        }
        final String expectedDigest = stripDigestPrefix(state.optString("apkDigest", ""));
        final String finalName = safeFileName(apkName);
        Thread thread = new Thread(() -> runDownload(apkUrl, finalName, expectedDigest),
                "ytmc-app-update-download");
        thread.start();
        return true;
    }

    public void cancelDownload() {
        downloadCancelled = true;
        HttpURLConnection conn = activeConnection;
        if (conn != null) {
            conn.disconnect();
        }
    }

    public synchronized void installDownloaded() throws Exception {
        JSONObject state = readStateFile(stateFile);
        String path = state.optString("downloadedPath", "");
        File apk = path.isEmpty() ? null : new File(path);
        if (STATE_DOWNLOADING.equals(downloadState)) {
            throw new Exception("Download still in progress.");
        }
        if (apk == null || !apk.exists()) {
            throw new Exception("No downloaded update is ready to install.");
        }
        if (!canRequestInstalls()) {
            throw new Exception("Install permission is not allowed yet. "
                    + "Tap Allow Installs for This App first.");
        }
        PackageInstaller installer = appContext.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(appContext.getPackageName());
        params.setSize(apk.length());
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try (InputStream in = new FileInputStream(apk)) {
            try (OutputStream out = session.openWrite("update.apk", 0, apk.length())) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                session.fsync(out);
            }
        }
        Intent receiverIntent = new Intent(appContext, UpdateInstallReceiver.class);
        // The installer fills result extras into this PendingIntent,
        // so it must be mutable; an immutable one is rejected.
        PendingIntent pending = PendingIntent.getBroadcast(
                appContext, 0, receiverIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        session.commit(pending.getIntentSender());
        session.close();
        downloadState = STATE_INSTALLING;
        downloadError = "";
        persistDownloadState();
    }

    public void checkOnLaunch() {
        try {
            JSONObject state = readStateFile(stateFile);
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
                if (isOnUnmeteredNetwork()) {
                    // WiFi only: fetch quietly so the update is ready
                    // to install before the user even opens Settings.
                    startDownload();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "APP_UPDATE_CHECK_FAILED err=" + e);
        }
    }

    private void runDownload(String apkUrl, String apkName, String expectedDigest) {
        File updateDir = new File(appContext.getCacheDir(), "update");
        //noinspection ResultOfMethodCallIgnored
        updateDir.mkdirs();
        File target = new File(updateDir, apkName);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(apkUrl).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestProperty("User-Agent", "YTMC-Android");
            activeConnection = conn;
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new Exception("GitHub returned HTTP " + code);
            }
            long total = conn.getContentLengthLong();
            if (total > 0) {
                downloadTotalBytes = total;
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long downloaded = 0;
            long lastNotifyAt = 0;
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (downloadCancelled) {
                        throw new Exception("Download cancelled.");
                    }
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    downloaded += read;
                    downloadBytes = downloaded;
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastNotifyAt >= 500) {
                        lastNotifyAt = nowMs;
                        notifyDownloadProgress();
                    }
                }
            }
            downloadState = STATE_VERIFYING;
            notifyDownloadProgress();
            String actualDigest = toHex(digest.digest());
            if (!expectedDigest.isEmpty() && !expectedDigest.equalsIgnoreCase(actualDigest)) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                downloadState = STATE_ERROR;
                downloadError = "Downloaded file failed its checksum. It was deleted; "
                        + "check for updates again.";
                Log.w(TAG, "APP_UPDATE_DIGEST_MISMATCH expected=" + expectedDigest
                        + " actual=" + actualDigest);
                cancelDownloadNotification();
                return;
            }
            JSONObject state = readStateFile(stateFile);
            state.put("downloadedPath", target.getAbsolutePath());
            state.put("downloadState", STATE_DOWNLOADED);
            writeStateFile(stateFile, state);
            downloadState = STATE_DOWNLOADED;
            downloadError = "";
            cancelDownloadNotification();
            notifyDownloadedReady(state.optString("latestVersion", ""));
            Log.w(TAG, "APP_UPDATE_DOWNLOADED bytes=" + downloaded + " digestOk=true");
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            downloadState = STATE_ERROR;
            downloadError = downloadCancelled
                    ? "Download cancelled."
                    : ("Download failed: " + e.getMessage());
            Log.w(TAG, "APP_UPDATE_DOWNLOAD_FAILED err=" + e);
            cancelDownloadNotification();
        } finally {
            activeConnection = null;
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static boolean isStaleDownloadState(String persistedState, String latestVersion,
                                        String currentVersion) {
        if (!STATE_INSTALLED.equals(persistedState)
                && !STATE_DOWNLOADED.equals(persistedState)
                && !STATE_ERROR.equals(persistedState)) {
            return false;
        }
        if (latestVersion == null || latestVersion.isEmpty()
                || currentVersion == null || currentVersion.isEmpty()) {
            return false;
        }
        return compareVersions(latestVersion, currentVersion) <= 0;
    }

    private void reconcileInstalledState(JSONObject state) {
        String persistedState = state.optString("downloadState", "");
        if (!isStaleDownloadState(persistedState, state.optString("latestVersion", ""),
                currentVersion())) {
            return;
        }
        String downloadedPath = state.optString("downloadedPath", "");
        if (!downloadedPath.isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            new File(downloadedPath).delete();
        }
        File updateDir = new File(appContext.getCacheDir(), "update");
        File[] leftovers = updateDir.listFiles();
        if (leftovers != null) {
            for (File leftover : leftovers) {
                if (leftover.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    leftover.delete();
                }
            }
        }
        downloadState = STATE_IDLE;
        downloadBytes = 0;
        downloadTotalBytes = 0;
        downloadError = "";
        state.remove("downloadState");
        state.remove("downloadedPath");
        state.remove("downloadError");
        try {
            writeStateFile(stateFile, state);
        } catch (Exception ignored) {
        }
    }

    private JSONObject buildStatus(JSONObject state) {
        reconcileInstalledState(state);
        // The install receiver runs outside this instance and records
        // its result in the state file; adopt terminal states from
        // disk so the panel does not stay stuck on "installing".
        String persistedState = state.optString("downloadState", "");
        if (STATE_DOWNLOADED.equals(persistedState) || STATE_ERROR.equals(persistedState)
                || STATE_INSTALLED.equals(persistedState)) {
            downloadState = persistedState;
            downloadError = userFacingInstallError(state.optString("downloadError", ""));
            if (STATE_DOWNLOADED.equals(persistedState)) {
                downloadBytes = downloadTotalBytes;
            }
        }
        JSONObject out = new JSONObject();
        try {
            String current = currentVersion();
            String latest = state.optString("latestVersion", "");
            out.put("currentVersion", current);
            out.put("latestVersion", latest.isEmpty() ? JSONObject.NULL : latest);
            out.put("updateAvailable",
                    !latest.isEmpty() && compareVersions(latest, current) > 0);
            out.put("releaseUrl", state.optString("releaseUrl", ""));
            out.put("apkName", state.optString("apkName", ""));
            out.put("apkSizeBytes", state.optLong("apkSizeBytes", 0));
            out.put("lastCheckedAt", state.optLong("lastCheckedAt", 0));
            out.put("downloadState", downloadState);
            out.put("downloadPercent", downloadTotalBytes > 0
                    ? (int) Math.min(100, downloadBytes * 100 / downloadTotalBytes) : 0);
            out.put("downloadBytes", downloadBytes);
            out.put("downloadTotalBytes", downloadTotalBytes);
            if (!downloadError.isEmpty()) {
                out.put("downloadError", downloadError);
            }
            String checkError = state.optString("checkError", "");
            if (!checkError.isEmpty()) {
                out.put("error", checkError);
            }
            out.put("canRequestInstalls", canRequestInstalls());
        } catch (Exception ignored) {
        }
        return out;
    }

    private boolean canRequestInstalls() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return true;
        }
        return appContext.getPackageManager().canRequestPackageInstalls();
    }

    private void persistDownloadState() {
        JSONObject state = readStateFile(stateFile);
        String persistedState = state.optString("downloadState", "");
        if (STATE_DOWNLOADED.equals(persistedState)
                && state.has("downloadError")) {
            downloadState = persistedState;
            downloadError = userFacingInstallError(state.optString("downloadError", ""));
            return;
        }
        try {
            state.put("downloadState", downloadState);
            writeStateFile(stateFile, state);
        } catch (Exception ignored) {
        }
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

    private void notifyUpdateAvailable(JSONObject status) {
        try {
            NotificationManager manager = notificationManager();
            if (manager == null) {
                return;
            }
            NotificationCompat.Builder builder = new NotificationCompat.Builder(
                    appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("YTMC update available")
                    .setContentText("Version " + status.optString("latestVersion", "")
                            + " is ready. Open the app to download and install it.")
                    .setContentIntent(launchPendingIntent())
                    .setAutoCancel(true);
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (Exception e) {
            Log.w(TAG, "APP_UPDATE_NOTIFY_FAILED err=" + e);
        }
    }

    private void notifyDownloadProgress() {
        try {
            NotificationManager manager = notificationManager();
            if (manager == null) {
                return;
            }
            NotificationCompat.Builder builder = new NotificationCompat.Builder(
                    appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("Downloading YTMC update")
                    .setOngoing(true)
                    .setOnlyAlertOnce(true);
            if (downloadTotalBytes > 0) {
                int percent = (int) Math.min(100, downloadBytes * 100 / downloadTotalBytes);
                builder.setProgress(100, percent, false);
                builder.setContentText(percent + "%");
            } else {
                builder.setProgress(0, 0, true);
            }
            manager.notify(DOWNLOAD_NOTIFICATION_ID, builder.build());
        } catch (Exception ignored) {
        }
    }

    private void notifyDownloadedReady(String version) {
        try {
            NotificationManager manager = notificationManager();
            if (manager == null) {
                return;
            }
            NotificationCompat.Builder builder = new NotificationCompat.Builder(
                    appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("YTMC update downloaded")
                    .setAutoCancel(true);
            if (canRequestInstalls()) {
                builder.setContentText("Version " + version
                        + " is verified and ready. Tap to install it now.");
                builder.setContentIntent(installTriggerPendingIntent());
            } else {
                builder.setContentText("Version " + version
                        + " is verified and ready. Open the app to allow installs and tap Install.");
                builder.setContentIntent(launchPendingIntent());
            }
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (Exception ignored) {
        }
    }

    private PendingIntent installTriggerPendingIntent() {
        Intent intent = new Intent(appContext, UpdateInstallReceiver.class);
        intent.setAction(UpdateInstallReceiver.ACTION_INSTALL_TRIGGER);
        return PendingIntent.getBroadcast(
                appContext, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private boolean isOnUnmeteredNetwork() {
        try {
            android.net.ConnectivityManager connectivity =
                    (android.net.ConnectivityManager)
                            appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivity == null) {
                return false;
            }
            android.net.Network network = connectivity.getActiveNetwork();
            if (network == null) {
                return false;
            }
            android.net.NetworkCapabilities caps =
                    connectivity.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(
                    android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(
                    android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void cancelDownloadNotification() {
        try {
            NotificationManager manager = notificationManager();
            if (manager != null) {
                manager.cancel(DOWNLOAD_NOTIFICATION_ID);
            }
        } catch (Exception ignored) {
        }
    }

    private NotificationManager notificationManager() {
        NotificationManager manager = (NotificationManager)
                appContext.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
        }
        return manager;
    }

    private PendingIntent launchPendingIntent() {
        Intent intent = appContext.getPackageManager()
                .getLaunchIntentForPackage(appContext.getPackageName());
        if (intent == null) {
            intent = new Intent(Intent.ACTION_VIEW);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(
                appContext, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static String userFacingInstallError(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (raw.contains("ABORTED") || raw.contains("reject")
                || raw.toLowerCase(java.util.Locale.ROOT).contains("cancel")) {
            return "Install was cancelled. The downloaded update is ready when you want it.";
        }
        if (raw.contains("INCOMPATIBLE") || raw.contains("signature")
                || raw.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")) {
            return "This update cannot be installed over the current app. "
                    + "Download a fresh copy from the release page and reinstall once.";
        }
        if (raw.contains("BLOCKED")) {
            return "Installs are blocked by device policy on this phone.";
        }
        if (raw.contains("STORAGE") || raw.contains("space")) {
            return "Not enough free space to install the update.";
        }
        if (raw.contains("CONFLICT")) {
            return "A different version of the app is already installed. "
                    + "Uninstall it first, then install this update.";
        }
        if (raw.startsWith("INSTALL_FAILED")) {
            return "The install did not complete. The downloaded update is ready to try again.";
        }
        return raw;
    }

    static void recordInstallResult(Context context, String newState, String error) {
        try {
            File dir = new File(context.getFilesDir(), "data");
            File stateFile = new File(dir, "app-update.json");
            synchronized (UpdateService.class) {
                JSONObject state = readStateFile(stateFile);
                state.put("downloadState", newState);
                if (error != null && !error.isEmpty()) {
                    state.put("downloadError", userFacingInstallError(error));
                } else {
                    state.remove("downloadError");
                }
                writeStateFile(stateFile, state);
            }
        } catch (Exception e) {
            Log.w(TAG, "APP_UPDATE_RECORD_RESULT_FAILED err=" + e);
        }
    }

    static void notifyInstallAction(Context context, PendingIntent pending) {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(new NotificationChannel(
                        CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT));
            }
            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Confirm the YTMC update")
                    .setContentText("Tap to open the system install confirmation.")
                    .setContentIntent(pending)
                    .setAutoCancel(true);
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (Exception ignored) {
        }
    }

    static void notifyInstalled(Context context) {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(new NotificationChannel(
                        CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Intent launch = context.getPackageManager()
                    .getLaunchIntentForPackage(context.getPackageName());
            PendingIntent pending = launch == null ? null : PendingIntent.getActivity(
                    context, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("YTMC updated")
                    .setContentText("Tap to open the updated app.")
                    .setAutoCancel(true);
            if (pending != null) {
                builder.setContentIntent(pending);
            }
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (Exception ignored) {
        }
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

    static JSONObject selectAsset(JSONArray assets, String abi) {
        if (assets == null) {
            return null;
        }
        JSONObject universal = null;
        JSONObject first = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            String name = asset.optString("name", "");
            if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                continue;
            }
            if (first == null) {
                first = asset;
            }
            if (abi != null && !abi.isEmpty() && name.contains(abi)) {
                return asset;
            }
            boolean sized = name.contains("arm64") || name.contains("x86_64")
                    || name.contains("x86");
            if (!sized && universal == null) {
                universal = asset;
            }
        }
        return universal != null ? universal : first;
    }

    static String stripDigestPrefix(String digest) {
        if (digest == null) {
            return "";
        }
        String trimmed = digest.trim();
        int colon = trimmed.indexOf(':');
        return colon >= 0 ? trimmed.substring(colon + 1) : trimmed;
    }

    static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    private static String safeFileName(String name) {
        String base = name == null ? "" : name.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        return base.isEmpty() ? "ytmc-update.apk" : base;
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

    private static JSONObject readStateFile(File file) {
        JSONObject state = new JSONObject();
        try {
            String raw = JsonFiles.readIfExists(file);
            if (raw != null && !raw.trim().isEmpty()) {
                state = new JSONObject(raw);
            }
        } catch (Exception ignored) {
        }
        return state;
    }

    private static void writeStateFile(File file, JSONObject state) throws Exception {
        File parent = file.getParentFile();
        if (parent == null) {
            throw new Exception("State file has no parent directory.");
        }
        //noinspection ResultOfMethodCallIgnored
        parent.mkdirs();
        File tmp = new File(parent, file.getName() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(state.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(file)) {
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(state.toString().getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
