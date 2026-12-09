package com.ytmc.converter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Small JSON file helpers mirroring desktop atomic write pattern
 * (write tmp file in same dir, rename over target).
 */
public final class JsonFiles {

    private JsonFiles() {
    }

    /**
     * API-safe replacement for InputStream.readAllBytes (API 33+ only),
     * so the app stays safe on the oldest supported Android versions.
     */
    public static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    public static byte[] readAllBytes(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readAllBytes(in);
        }
    }

    public static String readIfExists(File file) {
        try {
            if (!file.exists()) {
                return null;
            }
            return new String(readAllBytes(file), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void atomicWrite(File file, String content) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, file.getName() + "." + android.os.Process.myPid() + ".part");
        try (FileWriter w = new FileWriter(tmp, false)) {
            w.write(content);
        }
        if (!tmp.renameTo(file)) {
            try (InputStream in = new FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
