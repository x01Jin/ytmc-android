package com.ytmc.converter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UrlServiceTest {

    private static final String ID = "dQw4w9WgXcQ";

    @Test
    public void extractsWatchUrl() {
        assertEquals(ID, UrlService.extractYouTubeId("https://www.youtube.com/watch?v=" + ID));
        assertEquals(ID, UrlService.extractYouTubeId("youtube.com/watch?v=" + ID + "&list=PL123"));
        assertEquals(ID, UrlService.extractYouTubeId("https://www.youtube.com/watch?list=PL123&v=" + ID));
    }

    @Test
    public void extractsShortAndAlternateForms() {
        assertEquals(ID, UrlService.extractYouTubeId("https://youtu.be/" + ID));
        assertEquals(ID, UrlService.extractYouTubeId("https://www.youtube.com/shorts/" + ID));
        assertEquals(ID, UrlService.extractYouTubeId("https://www.youtube.com/live/" + ID));
        assertEquals(ID, UrlService.extractYouTubeId("https://www.youtube.com/embed/" + ID));
        assertEquals(ID, UrlService.extractYouTubeId("https://m.youtube.com/watch?v=" + ID));
        assertEquals(ID, UrlService.extractYouTubeId("https://music.youtube.com/watch?v=" + ID));
    }

    @Test
    public void acceptsBareIdAndTrimsWhitespace() {
        assertEquals(ID, UrlService.extractYouTubeId("  " + ID + "  "));
    }

    @Test
    public void rejectsInvalidInput() {
        assertNull(UrlService.extractYouTubeId(null));
        assertNull(UrlService.extractYouTubeId(""));
        assertNull(UrlService.extractYouTubeId("not a url at all"));
        assertNull(UrlService.extractYouTubeId("https://vimeo.com/12345678901"));
        assertNull(UrlService.extractYouTubeId("dQw4w9WgXc")); // 10 chars
        assertNull(UrlService.extractYouTubeId("dQw4w9WgXcQZ")); // 12 chars
    }

    @Test
    public void parsesTimestamps() {
        assertEquals(Long.valueOf(90), UrlService.parseTimestamp("https://youtu.be/x?t=90"));
        assertEquals(Long.valueOf(3723), UrlService.parseTimestamp("https://youtu.be/x?t=1h2m3s"));
        assertEquals(Long.valueOf(120), UrlService.parseTimestamp("https://youtu.be/x?t=2m"));
        assertEquals(Long.valueOf(45), UrlService.parseTimestamp("https://youtu.be/x?t=45s"));
        assertNull(UrlService.parseTimestamp("https://youtu.be/x"));
        assertNull(UrlService.parseTimestamp(null));
    }

    @Test
    public void parseYouTubeInputBuildsCanonicalUrl() {
        UrlService.Parsed parsed = UrlService.parseYouTubeInput("https://youtu.be/" + ID + "?t=75");
        assertTrue(parsed.isValid);
        assertEquals(ID, parsed.videoId);
        assertEquals("https://www.youtube.com/watch?v=" + ID, parsed.canonicalUrl);
        assertEquals(Long.valueOf(75), parsed.timestampSeconds);
    }

    @Test
    public void parseYouTubeInputRejectsInvalid() {
        UrlService.Parsed parsed = UrlService.parseYouTubeInput("hello world");
        assertFalse(parsed.isValid);
        assertNull(parsed.videoId);
        assertNull(parsed.canonicalUrl);
    }
}
