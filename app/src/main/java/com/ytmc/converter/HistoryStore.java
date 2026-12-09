package com.ytmc.converter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Port of desktop historyStore.ts: data/history.json array, max 200,
 * newest unshifted, list sorted by (completedAt ?? createdAt) desc.
 */
public class HistoryStore {

    private static final int MAX_ENTRIES = 200;

    private final File historyFile;

    public HistoryStore(File dataDir) {
        this.historyFile = new File(dataDir, "history.json");
    }

    private List<JSONObject> readAll() {
        List<JSONObject> out = new ArrayList<>();
        String raw = JsonFiles.readIfExists(historyFile);
        if (raw == null) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject entry = arr.optJSONObject(i);
                if (entry != null) {
                    out.add(entry);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void writeAll(List<JSONObject> entries) throws Exception {
        JSONArray arr = new JSONArray();
        int limit = Math.min(entries.size(), MAX_ENTRIES);
        for (int i = 0; i < limit; i++) {
            arr.put(entries.get(i));
        }
        JsonFiles.atomicWrite(historyFile, arr.toString(2));
    }

    public synchronized void add(JSONObject entry) throws Exception {
        List<JSONObject> entries = readAll();
        String jobId = entry.optString("jobId", "");
        entries.removeIf(e -> jobId.equals(e.optString("jobId", "")));
        entries.add(0, entry);
        writeAll(entries);
    }

    public synchronized JSONArray list() {
        List<JSONObject> entries = readAll();
        Collections.sort(entries, (a, b) -> {
            long aTime = a.has("completedAt") ? a.optLong("completedAt") : a.optLong("createdAt");
            long bTime = b.has("completedAt") ? b.optLong("completedAt") : b.optLong("createdAt");
            // Desktop uses ?? so a present 0 falls through only when null;
            // org.json numbers are never null here, optLong mirrors intent.
            if (a.has("completedAt")) {
                aTime = a.optLong("completedAt");
            }
            if (b.has("completedAt")) {
                bTime = b.optLong("completedAt");
            }
            return Long.compare(bTime, aTime);
        });
        JSONArray arr = new JSONArray();
        for (JSONObject e : entries) {
            arr.put(e);
        }
        return arr;
    }

    public synchronized boolean remove(String jobId) throws Exception {
        List<JSONObject> entries = readAll();
        boolean existed = entries.stream().anyMatch(e -> jobId.equals(e.optString("jobId", "")));
        if (!existed) {
            return false;
        }
        entries.removeIf(e -> jobId.equals(e.optString("jobId", "")));
        writeAll(entries);
        return true;
    }

    public synchronized void clear() throws Exception {
        writeAll(new ArrayList<>());
    }
}
