package com.ytmc.converter;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SettingsServiceTest {

    @Test
    public void acceptsSafTreeUri() {
        String uri = "content://com.android.externalstorage.documents/tree/"
                + "45C3-1A04%3AMemory_%20Music";
        assertNull(SettingsService.validateDownloadsDir(uri));
    }

    @Test
    public void acceptsAbsoluteInternalPath() {
        assertNull(SettingsService.validateDownloadsDir(
                "/data/user/0/com.ytmc.converter/files/downloads"));
    }

    @Test
    public void rejectsEmpty() {
        String error = SettingsService.validateDownloadsDir("");
        assertNotNull(error);
        assertTrue(error.contains("required"));
        assertNotNull(SettingsService.validateDownloadsDir(null));
        assertNotNull(SettingsService.validateDownloadsDir("   "));
    }

    @Test
    public void rejectsRelativePath() {
        String error = SettingsService.validateDownloadsDir("downloads/music");
        assertNotNull(error);
        assertTrue(error.contains("absolute"));
    }

    @Test
    public void rejectsControlCharacters() {
        String error = SettingsService.validateDownloadsDir("/data/user/\nbad");
        assertNotNull(error);
        assertTrue(error.contains("invalid characters"));
    }

    @Test
    public void rejectsOverlongPaths() {
        StringBuilder sb = new StringBuilder("/");
        for (int i = 0; i < 4096; i++) {
            sb.append('a');
        }
        String error = SettingsService.validateDownloadsDir(sb.toString());
        assertNotNull(error);
        assertTrue(error.contains("too long"));
    }
}
