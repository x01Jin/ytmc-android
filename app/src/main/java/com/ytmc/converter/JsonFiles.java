package com.ytmc.converter;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Small JSON file helpers mirroring desktop atomic write pattern
 * (write tmp file in same dir, rename over target).
 */
public final class JsonFiles {

    private JsonFiles() {
    }

    public static String readIfExists(File file) {
        try {
            if (!file.exists()) {
                return null;
            }
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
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
            Files.move(tmp.toPath(), file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
