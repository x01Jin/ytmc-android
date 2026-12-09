package com.ytmc.converter;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Port of desktop jobManager.ts: in-memory job map, retention cleanup
 * after 2 hours, recent list sorted newest first (default limit 10).
 * Process termination differs: child processes are the in-process
 * yt-dlp library and FFmpegKit sessions, cancelled by ConversionService
 * through their own APIs instead of registered ChildProcesses.
 * Jobs are stored as JSONObjects in the desktop ConversionJob shape.
 * Returned objects are the live instances desktop returns by reference;
 * ApiRouter serializes snapshots under lock via snapshot().
 */
public class JobManager {

    private static final long JOB_RETENTION_MS = 2 * 60 * 60 * 1000L;

    private final Map<String, JSONObject> jobs = new LinkedHashMap<>();

    public synchronized JSONObject createJob(String id, String videoId, String title,
                                             String author, String thumbnail,
                                             String format, String bitrate) {
        cleanupOldJobsLocked();
        JSONObject job = new JSONObject();
        try {
            job.put("id", id);
            job.put("videoId", videoId);
            job.put("title", title);
            job.put("author", author);
            job.put("thumbnail", thumbnail);
            job.put("format", format);
            job.put("bitrate", bitrate);
            job.put("status", "queued");
            job.put("progress", 0);
            job.put("stageMessage", "Initializing conversion job...");
            job.put("createdAt", System.currentTimeMillis());
        } catch (Exception ignored) {
        }
        jobs.put(id, job);
        return job;
    }

    public synchronized JSONObject getJob(String id) {
        return jobs.get(id);
    }

    public synchronized JSONObject updateJob(String id, JSONObject updates) {
        JSONObject job = jobs.get(id);
        if (job == null) {
            return null;
        }
        Iterator<String> keys = updates.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            try {
                job.put(key, updates.opt(key));
            } catch (Exception ignored) {
            }
        }
        return job;
    }

    public synchronized JSONObject snapshot(String id) {
        JSONObject job = jobs.get(id);
        return job == null ? null : copyOf(job);
    }

    private JSONObject copyOf(JSONObject source) {
        JSONObject copy = new JSONObject();
        java.util.Iterator<String> keys = source.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            try {
                copy.put(key, source.opt(key));
            } catch (Exception ignored) {
            }
        }
        return copy;
    }

    public synchronized List<JSONObject> listRecentJobs() {
        return listRecentJobs(10);
    }

    public synchronized List<JSONObject> listRecentJobs(int limit) {
        cleanupOldJobsLocked();
        List<JSONObject> all = new ArrayList<>(jobs.values());
        all.sort((a, b) -> Long.compare(b.optLong("createdAt"), a.optLong("createdAt")));
        List<JSONObject> out = new ArrayList<>();
        int n = Math.min(limit, all.size());
        for (int i = 0; i < n; i++) {
            out.add(copyOf(all.get(i)));
        }
        return out;
    }

    public synchronized boolean isFinished(String id) {
        JSONObject job = jobs.get(id);
        if (job == null) {
            return true;
        }
        String status = job.optString("status", "");
        return status.equals("completed") || status.equals("error");
    }

    private void cleanupOldJobsLocked() {
        long cutoff = System.currentTimeMillis() - JOB_RETENTION_MS;
        jobs.entrySet().removeIf(e -> e.getValue().optLong("createdAt") < cutoff);
    }

    /** Helper for building partial updates without checked exceptions. */
    public static JSONObject patch(Object... keyValues) {
        JSONObject out = new JSONObject();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            try {
                Object value = keyValues[i + 1];
                out.put((String) keyValues[i],
                        value == null ? JSONObject.NULL : value);
            } catch (Exception ignored) {
            }
        }
        return out;
    }
}
