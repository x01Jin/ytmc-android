package com.ytmc.converter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal library index port for slice 2: data/library.json array of
 * records in the desktop LibraryRecord shape. Folder scanning,
 * artwork derivation, and tag re-reads arrive with the library slice;
 * conversions upsert their record here on completion.
 */
public class LibraryStore {

    private final File libraryFile;

    public LibraryStore(File dataDir) {
        this.libraryFile = new File(dataDir, "library.json");
    }

    private List<JSONObject> readAll() {
        List<JSONObject> out = new ArrayList<>();
        String raw = JsonFiles.readIfExists(libraryFile);
        if (raw == null) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject record = arr.optJSONObject(i);
                if (record != null) {
                    out.add(record);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void writeAll(List<JSONObject> records) throws Exception {
        JSONArray arr = new JSONArray();
        for (JSONObject r : records) {
            arr.put(r);
        }
        JsonFiles.atomicWrite(libraryFile, arr.toString(2));
    }

    public synchronized JSONArray list() {
        JSONArray arr = new JSONArray();
        for (JSONObject r : readAll()) {
            arr.put(r);
        }
        return arr;
    }

    public synchronized JSONObject findByJobId(String jobId) {
        for (JSONObject r : readAll()) {
            if (jobId.equals(r.optString("jobId", ""))) {
                return r;
            }
        }
        return null;
    }

    public synchronized void upsert(JSONObject record) throws Exception {
        String jobId = record.optString("jobId", "");
        List<JSONObject> records = readAll();
        records.removeIf(r -> jobId.equals(r.optString("jobId", "")));
        records.add(0, record);
        writeAll(records);
    }

    public synchronized boolean remove(String jobId) throws Exception {
        List<JSONObject> records = readAll();
        boolean existed = records.stream()
                .anyMatch(r -> jobId.equals(r.optString("jobId", "")));
        if (!existed) {
            return false;
        }
        records.removeIf(r -> jobId.equals(r.optString("jobId", "")));
        writeAll(records);
        return true;
    }
}
