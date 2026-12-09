package com.ytmc.converter;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;

/**
 * Port of desktop settingsService.ts, adapted for Android internal storage.
 * Desktop validates Windows path rules (reserved names, 260 char limit);
 * on Android the downloads dir is an app-private path (SAF picker arrives
 * in Phase 4 and will replace this string model). Kept: required check,
 * absolute path check, mkdirs, write probe, atomic JSON persistence to
 * data/settings.json with the same {"downloadsDir": "..."} shape.
 */
public class SettingsService {

    public static final String WRITE_TEST_FILENAME = ".writetest";

    private final File settingsFile;
    private final String defaultDownloadsDir;
    private String cachedDownloadsDir;

    public SettingsService(File dataDir, File defaultDownloadsDirFile) {
        this.settingsFile = new File(dataDir, "settings.json");
        this.defaultDownloadsDir = defaultDownloadsDirFile.getAbsolutePath();
        this.cachedDownloadsDir = null;
    }

    public synchronized String getDownloadsDir() {
        if (cachedDownloadsDir == null) {
            cachedDownloadsDir = defaultDownloadsDir;
            String raw = JsonFiles.readIfExists(settingsFile);
            if (raw != null) {
                try {
                    JSONObject parsed = new JSONObject(raw);
                    String stored = parsed.optString("downloadsDir", "");
                    if (!stored.isEmpty()) {
                        cachedDownloadsDir = stored;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return cachedDownloadsDir;
    }

    public String getDefaultDownloadsDir() {
        return defaultDownloadsDir;
    }

    public synchronized String updateDownloadsDir(String patchDownloadsDir) throws Exception {
        if (patchDownloadsDir == null && cachedDownloadsDir != null) {
            return cachedDownloadsDir;
        }
        String current = getDownloadsDir();
        String next = (patchDownloadsDir == null ? current : patchDownloadsDir).trim();
        String error = validateDownloadsDir(next);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        if (!next.startsWith("content://")) {
            File dir = new File(next);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File probe = new File(dir, WRITE_TEST_FILENAME);
            try (FileWriter w = new FileWriter(probe, false)) {
                w.write("ok");
            } catch (Exception e) {
                throw new IllegalArgumentException("Folder is not writable. Pick a folder you can write to.");
            }
            probe.delete();
        }
        JSONObject obj = new JSONObject();
        obj.put("downloadsDir", next);
        JsonFiles.atomicWrite(settingsFile, obj.toString(2));
        cachedDownloadsDir = next;
        return next;
    }

    public synchronized String resetDownloadsDir() throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("downloadsDir", defaultDownloadsDir);
        JsonFiles.atomicWrite(settingsFile, obj.toString(2));
        File dir = new File(defaultDownloadsDir);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        cachedDownloadsDir = defaultDownloadsDir;
        return defaultDownloadsDir;
    }

    static String validateDownloadsDir(String dir) {
        if (dir == null || dir.trim().isEmpty()) {
            return "Library folder path is required.";
        }
        String normalized = dir.trim();
        if (normalized.startsWith("content://")) {
            // Android SAF tree URI picked via the system document
            // picker. Persisted permission is held natively; library
            // file operations resolve through DocumentFile.
            return normalized.length() >= 4096 ? "Path is too long. Choose a shorter folder." : null;
        }
        if (!normalized.startsWith("/")) {
            return "Library folder must be an absolute path.";
        }
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c < 0x20) {
                return "Library folder path contains invalid characters.";
            }
        }
        if (normalized.length() >= 4096) {
            return "Path is too long. Choose a shorter folder.";
        }
        return null;
    }
}
