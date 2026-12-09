package com.ytmc.converter;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Bridges the two storage shapes downloadsDir can take on Android:
 * an internal absolute path (default) or a SAF tree content:// URI
 * picked by the user with a persisted permission grant. Writes always
 * land through the same dedupe and naming rules so callers do not care
 * which shape is active.
 */
public final class SafFiles {

    private SafFiles() {
    }

    public static boolean isSafUri(String downloadsDir) {
        return downloadsDir != null && downloadsDir.startsWith("content://");
    }

    /**
     * Computes a non-colliding final name in the target folder and
     * reflects it back through the returned holder array when needed.
     * Caller passes the desired display name; result may gain " (1)".
     */
    public static String dedupeName(Context context, String downloadsDir, String desiredName) {
        if (isSafUri(downloadsDir)) {
            DocumentFile tree = DocumentFile.fromTreeUri(context, Uri.parse(downloadsDir));
            if (tree != null && tree.exists()) {
                java.util.Set<String> existing = new java.util.HashSet<>();
                for (DocumentFile child : tree.listFiles()) {
                    existing.add(child.getName());
                }
                return dedupeAgainst(desiredName, existing);
            }
            return desiredName;
        }
        File dir = new File(downloadsDir);
        java.util.Set<String> existing = new java.util.HashSet<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                existing.add(f.getName());
            }
        }
        return dedupeAgainst(desiredName, existing);
    }

    private static String dedupeAgainst(String desiredName, java.util.Set<String> existing) {
        if (!existing.contains(desiredName)) {
            return desiredName;
        }
        String base = desiredName;
        String ext = "";
        int dot = desiredName.lastIndexOf('.');
        if (dot > 0) {
            base = desiredName.substring(0, dot);
            ext = desiredName.substring(dot);
        }
        for (int i = 1; i < 1000; i++) {
            String candidate = base + " (" + i + ")" + ext;
            if (!existing.contains(candidate)) {
                return candidate;
            }
        }
        return desiredName;
    }

    /**
     * Copies srcFile into the downloads location under finalName.
     * Returns the stored path string: absolute path for internal
     * storage, document URI string for SAF.
     */
    public static String copyIntoDownloads(Context context, String downloadsDir,
                                           File srcFile, String finalName) throws Exception {
        if (isSafUri(downloadsDir)) {
            DocumentFile tree = DocumentFile.fromTreeUri(context, Uri.parse(downloadsDir));
            if (tree == null || !tree.exists() || !tree.canWrite()) {
                throw new Exception("Picked folder is not writable. Pick the folder again in Settings.");
            }
            String mime = mimeForName(finalName);
            DocumentFile created = tree.createFile(mime, finalName);
            if (created == null) {
                throw new Exception("Could not create the finished file in the picked folder.");
            }
            ContentResolver resolver = context.getContentResolver();
            try (InputStream in = new FileInputStream(srcFile);
                 OutputStream out = resolver.openOutputStream(created.getUri())) {
                if (out == null) {
                    throw new Exception("Could not open the picked folder file for writing.");
                }
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            return created.getUri().toString();
        }
        File dir = new File(downloadsDir);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        File dest = new File(dir, finalName);
        try (InputStream in = new FileInputStream(srcFile);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return dest.getAbsolutePath();
    }

    public static InputStream openStored(Context context, String storedPath) throws Exception {
        if (storedPath.startsWith("content://")) {
            return context.getContentResolver().openInputStream(Uri.parse(storedPath));
        }
        return new FileInputStream(new File(storedPath));
    }

    public static long storedSize(Context context, String storedPath) {
        try {
            if (storedPath.startsWith("content://")) {
                DocumentFile doc = DocumentFile.fromSingleUri(context, Uri.parse(storedPath));
                return doc == null ? -1 : doc.length();
            }
            File f = new File(storedPath);
            return f.exists() ? f.length() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    public static boolean deleteStored(Context context, String storedPath) {
        try {
            if (storedPath.startsWith("content://")) {
                return DocumentsContract.deleteDocument(
                        context.getContentResolver(), Uri.parse(storedPath));
            }
            File f = new File(storedPath);
            return !f.exists() || f.delete();
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean storedExists(Context context, String storedPath) {
        if (storedPath.startsWith("content://")) {
            try {
                InputStream in = context.getContentResolver()
                        .openInputStream(Uri.parse(storedPath));
                if (in != null) {
                    in.close();
                    return true;
                }
            } catch (Exception ignored) {
            }
            return false;
        }
        return new File(storedPath).exists();
    }

    private static String mimeForName(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".flac")) {
            return "audio/flac";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        return "audio/ogg";
    }
}
