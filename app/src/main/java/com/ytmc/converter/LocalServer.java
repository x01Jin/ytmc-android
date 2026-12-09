package com.ytmc.converter;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Loopback HTTP server embedded in the app process. Serves the bundled
 * web UI from assets/www and the /api namespace on the same origin,
 * mirroring the desktop Express server shape. Binds 127.0.0.1 only.
 * Mutating /api calls (non-GET) require the per-process x-loopback-token
 * header published by GET /api/health, mirroring desktop server.ts.
 * Phase 3 slice 1 routes live in ApiRouter.
 */
public class LocalServer {

    public interface HealthSupplier {
        String getHealthJson();
    }

    private static final String TAG = "LocalServer";
    private static final int MAX_BODY_BYTES = 64 * 1024 * 1024;
    private static final int MAX_HEADER_BYTES = 64 * 1024;

    private final Context context;
    private final HealthSupplier healthSupplier;
    private final ApiRouter router;
    private final Supplier<String> tokenSupplier;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private int port = -1;

    public LocalServer(Context context, HealthSupplier healthSupplier,
                       ApiRouter router, Supplier<String> tokenSupplier) {
        this.context = context;
        this.healthSupplier = healthSupplier;
        this.router = router;
        this.tokenSupplier = tokenSupplier;
    }

    public int start() throws IOException {
        serverSocket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = serverSocket.getLocalPort();
        running = true;
        Thread acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    pool.execute(() -> handle(socket));
                } catch (IOException e) {
                    if (running) {
                        Log.w(TAG, "accept failed: " + e);
                    }
                }
            }
        });
        acceptThread.setName("local-server-accept");
        acceptThread.start();
        Log.w(TAG, "SERVER_READY port=" + port);
        return port;
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
    }

    private void handle(Socket socket) {
        try (socket) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            byte[] headerBytes = readHeaders(in);
            if (headerBytes == null) {
                return;
            }
            String headerText = new String(headerBytes, StandardCharsets.UTF_8);
            String[] lines = headerText.split("\r\n");
            if (lines.length == 0 || lines[0].isEmpty()) {
                return;
            }
            String[] parts = lines[0].split(" ");
            String method = parts.length > 0 ? parts[0].toUpperCase(Locale.ROOT) : "GET";
            String rawPath = parts.length > 1 ? parts[1] : "/";
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            lines[i].substring(colon + 1).trim());
                }
            }
            OutputStream out = socket.getOutputStream();
            int declaredLength = 0;
            try {
                declaredLength = Integer.parseInt(
                        headers.getOrDefault("content-length", "0").trim());
            } catch (Exception ignored) {
            }
            if (declaredLength > MAX_BODY_BYTES) {
                writeJson(out, 413, "{\"success\":false,\"error\":\"Payload too large\"}");
                return;
            }
            byte[] body = readBody(in, headers);
            String path = rawPath;
            String rawQuery = "";
            int q = path.indexOf('?');
            if (q >= 0) {
                rawQuery = path.substring(q + 1);
                path = path.substring(0, q);
            }
            if (path.startsWith("/api/health") && method.equals("GET")) {
                writeJson(out, 200, healthSupplier.getHealthJson());
                return;
            }
            if (path.startsWith("/api/")) {
                if (!method.equals("GET") && !method.equals("HEAD")) {
                    String provided = headers.getOrDefault("x-loopback-token", "");
                    String expected = tokenSupplier.get();
                    if (expected == null || !expected.equals(provided)) {
                        writeJson(out, 403, "{\"success\":false,\"error\":\"Forbidden\"}");
                        return;
                    }
                }
                Map<String, String> query = ApiRouter.parseQuery(rawQuery);
                ApiRouter.ApiResponse response = router.dispatch(method, path, query, headers, body);
                if (response.bodyBytes != null) {
                    writeBinary(out, response);
                } else {
                    writeJson(out, response.status, response.body);
                }
                return;
            }
            if (!method.equals("GET")) {
                writeJson(out, 405, "{\"success\":false,\"error\":\"Method not allowed\"}");
                return;
            }
            serveStatic(out, path);
        } catch (IOException e) {
            Log.w(TAG, "request failed: " + e);
        } catch (RuntimeException e) {
            Log.w(TAG, "request runtime failed: " + e);
        }
    }

    private byte[] readHeaders(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int state = 0;
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > MAX_HEADER_BYTES) {
                return null;
            }
            if (b == '\r') {
                state = (state == 0 || state == 2) ? state + 1 : 0;
            } else if (b == '\n') {
                if (state == 3) {
                    return buf.toByteArray();
                }
                state = (state == 1) ? 2 : 0;
            } else {
                state = 0;
            }
        }
        return buf.size() > 0 ? buf.toByteArray() : null;
    }

    private byte[] readBody(InputStream in, Map<String, String> headers) throws IOException {
        String lenHeader = headers.getOrDefault("content-length", "0");
        int len;
        try {
            len = Integer.parseInt(lenHeader.trim());
        } catch (NumberFormatException e) {
            len = 0;
        }
        if (len <= 0) {
            return new byte[0];
        }
        if (len > MAX_BODY_BYTES) {
            len = MAX_BODY_BYTES;
        }
        byte[] body = new byte[len];
        int offset = 0;
        while (offset < len) {
            int read = in.read(body, offset, len - offset);
            if (read < 0) {
                break;
            }
            offset += read;
        }
        if (offset == len) {
            return body;
        }
        byte[] trimmed = new byte[offset];
        System.arraycopy(body, 0, trimmed, 0, offset);
        return trimmed;
    }

    private void serveStatic(OutputStream out, String path) throws IOException {
        String clean = path;
        if (clean.contains("..")) {
            writeStatus(out, 404, "Not Found");
            return;
        }
        if (clean.equals("/")) {
            clean = "/index.html";
        }
        String assetPath = "www" + clean;
        AssetManager assets = context.getAssets();
        try (InputStream in = assets.open(assetPath)) {
            writeHead(out, 200, mimeFor(clean));
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
        } catch (IOException notFound) {
            writeStatus(out, 404, "Not Found");
        }
    }

    private String mimeFor(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (lower.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        if (lower.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (lower.endsWith(".json")) {
            return "application/json; charset=utf-8";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".ico")) {
            return "image/x-icon";
        }
        return "application/octet-stream";
    }

    private void writeBinary(OutputStream out, ApiRouter.ApiResponse response) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(response.status).append(' ').append(reasonFor(response.status)).append("\r\n");
        head.append("Content-Type: ").append(response.contentType == null
                ? "application/octet-stream" : response.contentType).append("\r\n");
        if (response.headers != null) {
            for (java.util.Map.Entry<String, String> header : response.headers.entrySet()) {
                head.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
            }
        }
        head.append("Content-Length: ").append(response.bodyBytes.length).append("\r\n");
        boolean hasCacheControl = response.headers != null && response.headers.keySet().stream()
                .anyMatch(key -> key.equalsIgnoreCase("Cache-Control"));
        if (!hasCacheControl) {
            head.append("Cache-Control: no-store\r\n");
        }
        head.append("Connection: close\r\n");
        head.append("\r\n");
        out.write(head.toString().getBytes(StandardCharsets.UTF_8));
        out.write(response.bodyBytes);
        out.flush();
    }

    private void writeJson(OutputStream out, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        writeHead(out, status, "application/json; charset=utf-8", body.length);
        out.write(body);
        out.flush();
    }

    private void writeStatus(OutputStream out, int status, String text) throws IOException {
        writeHead(out, status, "text/plain; charset=utf-8");
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private void writeHead(OutputStream out, int status, String mime) throws IOException {
        writeHead(out, status, mime, -1);
    }

    private void writeHead(OutputStream out, int status, String mime, int contentLength) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(reasonFor(status)).append("\r\n");
        head.append("Content-Type: ").append(mime).append("\r\n");
        if (contentLength >= 0) {
            head.append("Content-Length: ").append(contentLength).append("\r\n");
        }
        head.append("Cache-Control: no-store\r\n");
        head.append("Connection: close\r\n");
        head.append("\r\n");
        out.write(head.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private String reasonFor(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 409:
                return "Conflict";
            case 500:
                return "Internal Server Error";
            case 502:
                return "Bad Gateway";
            default:
                return "Error";
        }
    }
}
