package com.ytmc.converter;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal loopback HTTP server embedded in the app process.
 * Serves the bundled web UI from assets/www and the /api namespace on the
 * same origin (http://127.0.0.1:<ephemeral-port>), mirroring the desktop
 * Express server shape (server.ts). Phase 2 implements GET /api/health
 * and static file serving only. Phase 3 adds the service routes.
 * Binds 127.0.0.1 only. Other apps on the device cannot reach it without
 * guessing the ephemeral port, and mutating routes (Phase 3) will require
 * the per-process loopback token exactly like desktop.
 */
public class LocalServer {

    public interface HealthSupplier {
        String getHealthJson();
    }

    private static final String TAG = "LocalServer";

    private final Context context;
    private final HealthSupplier healthSupplier;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private int port = -1;

    public LocalServer(Context context, HealthSupplier healthSupplier) {
        this.context = context;
        this.healthSupplier = healthSupplier;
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
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String rawPath = parts.length > 1 ? parts[1] : "/";
            String headerLine;
            while ((headerLine = reader.readLine()) != null && !headerLine.isEmpty()) {
                // Phase 2 reads headers only; request bodies arrive with
                // service routes in Phase 3.
            }
            String path = rawPath;
            int q = path.indexOf('?');
            if (q >= 0) {
                path = path.substring(0, q);
            }
            OutputStream out = socket.getOutputStream();
            if (path.startsWith("/api/health")) {
                if (!"GET".equals(method)) {
                    writeJson(out, 405, "{\"success\":false,\"error\":\"Method not allowed\"}");
                    return;
                }
                writeJson(out, 200, healthSupplier.getHealthJson());
                return;
            }
            if (path.startsWith("/api/")) {
                writeJson(out, 404, "{\"success\":false,\"error\":\"API endpoint not found (Phase 2 skeleton)\"}");
                return;
            }
            serveStatic(out, path);
        } catch (IOException e) {
            Log.w(TAG, "request failed: " + e);
        }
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
            String mime = mimeFor(clean);
            writeHead(out, 200, mime);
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
        String reason = status == 200 ? "OK" : status == 404 ? "Not Found" : "Error";
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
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
}
