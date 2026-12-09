package com.ytmc.converter;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Minimal HTTPS GET helper for tag APIs and oEmbed, standing in for
 * desktop fetch(). Returns body on 2xx, null otherwise. Cookie values
 * from responses are only used by CookieService.autoFetchGuestSession
 * through getSetCookieHeaders and are never logged.
 */
public final class HttpJson {

    private HttpJson() {
    }

    public static class Response {
        public String body;
        public int status;
        public List<String> setCookieHeaders;
    }

    public static Response get(String url, Map<String, String> headers, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setInstanceFollowRedirects(true);
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) {
                    conn.setRequestProperty(h.getKey(), h.getValue());
                }
            }
            int status = conn.getResponseCode();
            Response response = new Response();
            response.status = status;
            response.setCookieHeaders = conn.getHeaderFields().get("Set-Cookie");
            InputStream in = status >= 200 && status < 300
                    ? conn.getInputStream()
                    : conn.getErrorStream();
            if (in != null) {
                response.body = new String(JsonFiles.readAllBytes(in), StandardCharsets.UTF_8);
            }
            return response;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static String getBody(String url, Map<String, String> headers, int timeoutMs) {
        Response r = get(url, headers, timeoutMs);
        if (r == null || r.status < 200 || r.status >= 300) {
            return null;
        }
        return r.body;
    }
}
