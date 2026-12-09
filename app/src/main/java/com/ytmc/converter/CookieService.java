package com.ytmc.converter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * Port of desktop cookieService.ts minus the POT strategy layer.
 * Android strategy is fallback-only (plan Spike 3 outcome): cookies are
 * used when a cookies file exists. Cookie VALUES are never returned by
 * the status API and never logged; status mirrors desktop fields.
 * Two files mirror desktop roles: cookies.txt (account/imported) wins
 * over guest-cookies.txt (auto-fetched guest session).
 */
public class CookieService {

    private final File cookiesFile;
    private final File guestCookiesFile;

    public CookieService(File dataDir) {
        this.cookiesFile = new File(dataDir, "cookies.txt");
        this.guestCookiesFile = new File(dataDir, "guest-cookies.txt");
    }

    public boolean hasCookies() {
        try {
            return cookiesFile.exists() && cookiesFile.length() > 10;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean hasGuestCookies() {
        try {
            return guestCookiesFile.exists() && guestCookiesFile.length() > 10;
        } catch (Exception e) {
            return false;
        }
    }

    public String getCookiesPath() {
        if (hasCookies()) {
            return cookiesFile.getAbsolutePath();
        }
        if (hasGuestCookies()) {
            return guestCookiesFile.getAbsolutePath();
        }
        return null;
    }

    public JSONObject getStatus() {
        JSONObject empty = new JSONObject();
        try {
            File active = hasCookies() ? cookiesFile : hasGuestCookies() ? guestCookiesFile : null;
            if (active == null) {
                empty.put("configured", false);
                empty.put("isAccountSession", false);
                empty.put("isGuestSession", false);
                empty.put("sizeBytes", 0);
                empty.put("lineCount", 0);
                empty.put("lastModified", JSONObject.NULL);
                empty.put("sampleDomains", new JSONArray());
                return empty;
            }
            String content = new String(JsonFiles.readAllBytes(active), StandardCharsets.UTF_8);
            List<String> lines = new ArrayList<>();
            for (String line : content.split("\n")) {
                if (!line.trim().isEmpty() && !line.startsWith("#")) {
                    lines.add(line);
                }
            }
            boolean isAccount = content.contains("SAPISID") || content.contains("LOGIN_INFO")
                    || content.contains("SSID") || content.contains("__Secure-3PAPISID");
            boolean isGuest = !isAccount
                    && (content.contains("VISITOR_INFO1_LIVE") || content.contains("YSC"));
            Set<String> domains = new LinkedHashSet<>();
            for (String line : lines) {
                String[] parts = line.split("\t");
                if (parts.length > 0 && !parts[0].isEmpty()) {
                    domains.add(parts[0].replaceFirst("^\\.", ""));
                }
            }
            JSONArray sample = new JSONArray();
            int n = 0;
            for (String d : domains) {
                if (n++ >= 5) {
                    break;
                }
                sample.put(d);
            }
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            empty.put("configured", true);
            empty.put("isAccountSession", isAccount);
            empty.put("isGuestSession", isGuest);
            empty.put("sizeBytes", active.length());
            empty.put("lineCount", lines.size());
            empty.put("lastModified", fmt.format(new Date(active.lastModified())));
            empty.put("sampleDomains", sample);
            return empty;
        } catch (Exception e) {
            JSONObject fallback = new JSONObject();
            try {
                fallback.put("configured", false);
                fallback.put("isAccountSession", false);
                fallback.put("isGuestSession", false);
                fallback.put("sizeBytes", 0);
                fallback.put("lineCount", 0);
                fallback.put("lastModified", JSONObject.NULL);
                fallback.put("sampleDomains", new JSONArray());
            } catch (Exception ignored) {
            }
            return fallback;
        }
    }

    public JSONObject autoFetchGuestSession() throws Exception {
        Map<String, String> headers = new java.util.HashMap<>();
        headers.put("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36");
        headers.put("Accept-Language", "en-US,en;q=0.9");
        headers.put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        HttpJson.Response response;
        try {
            response = HttpJson.get("https://www.youtube.com", headers, 15000);
        } catch (Exception e) {
            throw new Exception("Auto-fetch guest cookies failed: " + e.getMessage(), e);
        }
        if (response == null || response.setCookieHeaders == null
                || response.setCookieHeaders.isEmpty()) {
            throw new Exception("Auto-fetch guest cookies failed: YouTube did not return any session cookies.");
        }
        List<String> lines = new ArrayList<>();
        lines.add("# Netscape HTTP Cookie File");
        lines.add("# https://curl.se/docs/http-cookies.html");
        lines.add("# Auto-generated guest session for YouTube to Music Converter");
        lines.add("");
        long defaultExpires = System.currentTimeMillis() / 1000 + 86400L * 180;
        for (String raw : response.setCookieHeaders) {
            String[] parts = raw.split(";");
            if (parts.length == 0) {
                continue;
            }
            String first = parts[0].trim();
            int eq = first.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String name = first.substring(0, eq);
            String value = first.substring(eq + 1);
            if (value.isEmpty()) {
                continue;
            }
            String domain = ".youtube.com";
            String pathStr = "/";
            String secure = "TRUE";
            long expires = defaultExpires;
            for (int i = 1; i < parts.length; i++) {
                String p = parts[i].trim();
                String lower = p.toLowerCase(Locale.ROOT);
                if (lower.startsWith("domain=")) {
                    domain = p.substring(7);
                    if (!domain.startsWith(".")) {
                        domain = "." + domain;
                    }
                } else if (lower.startsWith("path=")) {
                    pathStr = p.substring(5);
                } else if (lower.startsWith("expires=")) {
                    try {
                        java.text.DateFormat df = new java.text.SimpleDateFormat(
                                "EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
                        Date parsed = df.parse(p.substring(8));
                        if (parsed != null) {
                            expires = parsed.getTime() / 1000;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            String flag = domain.startsWith(".") ? "TRUE" : "FALSE";
            lines.add(domain + "\t" + flag + "\t" + pathStr + "\t" + secure + "\t" + expires
                    + "\t" + name + "\t" + value);
        }
        String content = String.join("\n", lines);
        writeBytes(guestCookiesFile, content.getBytes(StandardCharsets.UTF_8));
        if (!hasCookies()) {
            writeBytes(cookiesFile, content.getBytes(StandardCharsets.UTF_8));
        }
        JSONObject status = getStatus();
        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("message", "Successfully provisioned fresh YouTube guest session ("
                + status.optInt("lineCount") + " cookies)!");
        result.put("count", status.optInt("lineCount"));
        return result;
    }

    public JSONObject testSession() {
        JSONObject diag = new JSONObject();
        try {
            diag.put("strategy", "fallback");
            diag.put("potReachable", false);
        } catch (Exception ignored) {
        }
        JSONObject status = getStatus();
        boolean account = status.optBoolean("isAccountSession", false);
        String cookiesPath = getCookiesPath();
        try {
            diag.put("cookiesUsed", cookiesPath != null);
        } catch (Exception ignored) {
        }
        try {
            String version = com.yausername.youtubedl_android.YoutubeDL.getInstance().versionName(null);
            if (version == null) {
                // versionName needs a context on some builds; treat a
                // completed init thread flag via MetadataService instead.
                // Here a null version just means unknown, execution below
                // is the real probe.
            }
        } catch (Exception ignored) {
        }
        try {
            com.yausername.youtubedl_android.YoutubeDLRequest request =
                    new com.yausername.youtubedl_android.YoutubeDLRequest(
                            "https://www.youtube.com/watch?v=dQw4w9WgXcQ");
            request.addOption("--simulate");
            request.addOption("--dump-json");
            request.addOption("--no-playlist");
            request.addOption("--no-warnings");
            if (cookiesPath != null) {
                request.addOption("--cookies", cookiesPath);
            }
            var response = com.yausername.youtubedl_android.YoutubeDL.getInstance()
                    .execute(request, "cookie-test");
            String out = response.getOut() == null ? "" : response.getOut();
            JSONObject data = new JSONObject(out.trim());
            JSONObject result = new JSONObject();
            result.put("success", true);
            result.put("message", account
                    ? "Verified! Your authenticated YouTube account session is working."
                    : "Verified! YouTube connection and JavaScript challenge solver are active.");
            result.put("isAccountSession", account);
            if (!data.optString("title", "").isEmpty()) {
                result.put("title", data.optString("title"));
            }
            if (!data.optString("duration_string", "").isEmpty()) {
                result.put("duration", data.optString("duration_string"));
            }
            mergeDiag(result, diag);
            return result;
        } catch (Exception e) {
            String errStr = String.valueOf(e);
            JSONObject result = new JSONObject();
            try {
                boolean isBot = errStr.matches("(?is).*(sign in to confirm|not a bot|bot|login_required|cookies-from-browser|403).*");
                String firstError = firstErrorLine(errStr);
                result.put("success", false);
                result.put("isAccountSession", account);
                result.put("message", isBot
                        ? "YouTube session test failed: Bot protection active. Please export fresh user cookies or click Auto-Fetch Guest Session."
                        : "YouTube session test failed to reach video streams.");
                result.put("errorDetails", firstError.isEmpty() ? trim(errStr, 300) : firstError);
                mergeDiag(result, diag);
            } catch (Exception ignored) {
            }
            return result;
        }
    }

    private static void writeBytes(File file, byte[] bytes) throws Exception {
        try (java.io.OutputStream out = new java.io.FileOutputStream(file)) {
            out.write(bytes);
        }
    }

    public JSONObject saveCookies(String rawText) throws Exception {
        if (rawText == null || rawText.trim().isEmpty()) {
            throw new IllegalArgumentException("Cookie content cannot be empty");
        }
        String trimmed = rawText.trim();
        String netscape = "";
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            try {
                JSONArray jsonList = new JSONArray(trimmed);
                List<String> lines = new ArrayList<>();
                lines.add("# Netscape HTTP Cookie File");
                lines.add("# Generated by YouTube to Music Converter");
                lines.add("# https://curl.haxx.se/rfc/cookie_spec.html");
                lines.add("");
                for (int i = 0; i < jsonList.length(); i++) {
                    JSONObject item = jsonList.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    String domain = item.optString("domain", "");
                    String name = item.optString("name", "");
                    if (domain.isEmpty() || name.isEmpty() || !item.has("value")) {
                        continue;
                    }
                    if (!domain.startsWith(".")) {
                        domain = "." + domain;
                    }
                    String flag = domain.startsWith(".") ? "TRUE" : "FALSE";
                    String pathStr = item.optString("path", "/");
                    if (pathStr.isEmpty()) {
                        pathStr = "/";
                    }
                    String secure = item.optBoolean("secure", false) ? "TRUE" : "FALSE";
                    long expiration = item.has("expirationDate")
                            ? (long) item.optDouble("expirationDate")
                            : System.currentTimeMillis() / 1000 + 86400L * 30;
                    lines.add(domain + "\t" + flag + "\t" + pathStr + "\t" + secure + "\t"
                            + expiration + "\t" + name + "\t" + item.optString("value", ""));
                }
                netscape = String.join("\n", lines);
            } catch (Exception ignored) {
            }
        }
        if (netscape.isEmpty()) {
            int valid = 0;
            for (String l : trimmed.split("\n")) {
                if (l.contains("\t") || l.startsWith("#")) {
                    valid++;
                }
            }
            if (valid == 0) {
                throw new IllegalArgumentException(
                        "Invalid cookie format. Please paste cookies in Netscape format or JSON format.");
            }
            netscape = trimmed;
        }
        File parent = cookiesFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        writeBytes(cookiesFile, netscape.getBytes(StandardCharsets.UTF_8));
        JSONObject status = getStatus();
        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("message", "Successfully saved " + status.optInt("lineCount") + " cookies! "
                + (status.optBoolean("isAccountSession", false)
                        ? "(Account Session detected)" : "(Session cookies loaded)"));
        result.put("count", status.optInt("lineCount"));
        return result;
    }

    public JSONObject clearCookies() {
        try {
            cookiesFile.delete();
        } catch (Exception ignored) {
        }
        try {
            guestCookiesFile.delete();
        } catch (Exception ignored) {
        }
        JSONObject result = new JSONObject();
        try {
            result.put("success", true);
        } catch (Exception ignored) {
        }
        return result;
    }

    private void mergeDiag(JSONObject target, JSONObject diag) {
        try {
            target.put("strategy", diag.optString("strategy", "fallback"));
            target.put("potReachable", diag.optBoolean("potReachable", false));
            target.put("cookiesUsed", diag.optBoolean("cookiesUsed", false));
        } catch (Exception ignored) {
        }
    }

    private String firstErrorLine(String text) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\n")) {
            if (line.contains("ERROR:")) {
                return line;
            }
        }
        return "";
    }

    private String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
