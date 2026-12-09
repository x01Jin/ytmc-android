package com.ytmc.converter;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of desktop server/services/urlService.ts. Patterns identical.
 */
public final class UrlService {

    private UrlService() {
    }

    public static class Parsed {
        public boolean isValid;
        public String videoId;
        public String canonicalUrl;
        public Long timestampSeconds;
    }

    private static final Pattern ID_ONLY = Pattern.compile("^[a-zA-Z0-9_-]{11}$");
    private static final Pattern[] PATTERNS = {
            Pattern.compile("(?:https?://)?(?:www\\.|m\\.|music\\.)?youtube\\.com/watch\\?(?:[^&]+&)*v=([a-zA-Z0-9_-]{11})"),
            Pattern.compile("(?:https?://)?youtu\\.be/([a-zA-Z0-9_-]{11})"),
            Pattern.compile("(?:https?://)?(?:www\\.)?youtube\\.com/embed/([a-zA-Z0-9_-]{11})"),
            Pattern.compile("(?:https?://)?(?:www\\.)?youtube\\.com/shorts/([a-zA-Z0-9_-]{11})"),
            Pattern.compile("(?:https?://)?(?:www\\.)?youtube\\.com/live/([a-zA-Z0-9_-]{11})"),
    };

    public static String extractYouTubeId(String input) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        if (ID_ONLY.matcher(trimmed).matches()) {
            return trimmed;
        }
        for (Pattern pattern : PATTERNS) {
            Matcher m = pattern.matcher(trimmed);
            if (m.find()) {
                return m.group(1);
            }
        }
        return null;
    }

    public static Long parseTimestamp(String input) {
        if (input == null) {
            return null;
        }
        Matcher tMatch = Pattern.compile("[?&]t=([0-9hms]+)", Pattern.CASE_INSENSITIVE).matcher(input);
        if (!tMatch.find()) {
            return null;
        }
        String raw = tMatch.group(1);
        if (raw.matches("\\d+")) {
            return Long.parseLong(raw);
        }
        long total = 0;
        total += groupLong(raw, "(\\d+)h") * 3600;
        total += groupLong(raw, "(\\d+)m") * 60;
        total += groupLong(raw, "(\\d+)s");
        return total > 0 ? total : null;
    }

    private static long groupLong(String raw, String regex) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(raw);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    public static Parsed parseYouTubeInput(String input) {
        Parsed parsed = new Parsed();
        String videoId = extractYouTubeId(input == null ? "" : input);
        if (videoId == null) {
            parsed.isValid = false;
            parsed.videoId = null;
            parsed.canonicalUrl = null;
            return parsed;
        }
        parsed.isValid = true;
        parsed.videoId = videoId;
        parsed.canonicalUrl = "https://www.youtube.com/watch?v=" + videoId;
        parsed.timestampSeconds = parseTimestamp(input);
        return parsed;
    }
}
