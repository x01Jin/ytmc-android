package com.ytmc.converter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Port of desktop tagFetcherService.ts (iTunes, Deezer, MusicBrainz),
 * including deduplicateAndRank scoring, caps (10 per source, 12 final).
 * Candidates are built as JSONObjects mirroring desktop field presence:
 * empty strings are kept where desktop keeps them.
 */
public class TagFetcherService {

    private static final int REQUEST_TIMEOUT_MS = 5000;

    public JSONArray searchTags(String query, String source) {
        String trimmed = query == null ? "" : query.trim();
        JSONArray empty = new JSONArray();
        if (trimmed.isEmpty()) {
            return empty;
        }
        String src = source == null ? "all" : source;
        List<Callable<JSONArray>> tasks = new ArrayList<>();
        if (src.equals("all") || src.equals("itunes")) {
            tasks.add(() -> fetchFromItunes(trimmed));
        }
        if (src.equals("all") || src.equals("deezer")) {
            tasks.add(() -> fetchFromDeezer(trimmed));
        }
        if (src.equals("all") || src.equals("musicbrainz")) {
            tasks.add(() -> fetchFromMusicBrainz(trimmed));
        }
        List<JSONObject> all = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, tasks.size()));
        try {
            List<Future<JSONArray>> futures = new ArrayList<>();
            for (Callable<JSONArray> task : tasks) {
                futures.add(pool.submit(task));
            }
            for (Future<JSONArray> f : futures) {
                try {
                    JSONArray arr = f.get();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o != null) {
                                all.add(o);
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return deduplicateAndRank(all, trimmed);
    }

    private JSONArray fetchFromItunes(String query) {
        JSONArray out = new JSONArray();
        try {
            String endpoint = "https://itunes.apple.com/search?term="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&entity=song&limit=10";
            Map<String, String> headers = new HashMap<>();
            headers.put("Accept", "application/json");
            String body = HttpJson.getBody(endpoint, headers, REQUEST_TIMEOUT_MS);
            if (body == null) {
                return out;
            }
            JSONObject json = new JSONObject(body);
            JSONArray results = json.optJSONArray("results");
            if (results == null) {
                return out;
            }
            for (int idx = 0; idx < results.length(); idx++) {
                JSONObject r = results.optJSONObject(idx);
                if (r == null) {
                    continue;
                }
                String cover = r.optString("artworkUrl100", "");
                if (!cover.isEmpty()) {
                    cover = cover.replaceFirst("/\\d+x\\d+bb\\.", "/600x600bb.");
                }
                String releaseDate = r.optString("releaseDate", "");
                String year = releaseDate.length() >= 4 ? releaseDate.substring(0, 4) : "";
                JSONObject c = new JSONObject();
                c.put("id", "itunes_" + (r.has("trackId") ? r.optString("trackId") : String.valueOf(idx)));
                c.put("source", "itunes");
                c.put("title", optOr(r, "trackName", "Unknown Title"));
                c.put("artist", optOr(r, "artistName", "Unknown Artist"));
                String album = r.optString("collectionName", "");
                if (album.isEmpty()) {
                    album = r.optString("trackName", "");
                }
                c.put("album", album.isEmpty() ? "Single" : album);
                c.put("albumArtist", r.optString("artistName", ""));
                c.put("year", year);
                c.put("genre", r.optString("primaryGenreName", ""));
                c.put("trackNumber", r.has("trackNumber") ? String.valueOf(r.optInt("trackNumber")) : "");
                c.put("coverUrl", cover);
                c.put("previewUrl", r.optString("previewUrl", ""));
                out.put(c);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private JSONArray fetchFromDeezer(String query) {
        JSONArray out = new JSONArray();
        try {
            String endpoint = "https://api.deezer.com/search?q="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&limit=10";
            Map<String, String> headers = new HashMap<>();
            headers.put("Accept", "application/json");
            String body = HttpJson.getBody(endpoint, headers, REQUEST_TIMEOUT_MS);
            if (body == null) {
                return out;
            }
            JSONObject json = new JSONObject(body);
            JSONArray data = json.optJSONArray("data");
            if (data == null) {
                return out;
            }
            for (int idx = 0; idx < data.length(); idx++) {
                JSONObject d = data.optJSONObject(idx);
                if (d == null) {
                    continue;
                }
                JSONObject album = d.optJSONObject("album");
                JSONObject artist = d.optJSONObject("artist");
                String cover = "";
                if (album != null) {
                    cover = firstNonEmpty(album, "cover_xl", "cover_big", "cover_medium");
                }
                JSONObject c = new JSONObject();
                c.put("id", "deezer_" + (d.has("id") ? d.optString("id") : String.valueOf(idx)));
                c.put("source", "deezer");
                String title = d.optString("title", "");
                if (title.isEmpty()) {
                    title = d.optString("title_short", "");
                }
                c.put("title", title.isEmpty() ? "Unknown Title" : title);
                String artistName = artist == null ? "" : artist.optString("name", "");
                c.put("artist", artistName.isEmpty() ? "Unknown Artist" : artistName);
                String albumTitle = album == null ? "" : album.optString("title", "");
                c.put("album", albumTitle.isEmpty() ? "Single" : albumTitle);
                c.put("albumArtist", artistName);
                c.put("year", "");
                c.put("genre", "");
                c.put("coverUrl", cover);
                c.put("previewUrl", d.optString("preview", ""));
                out.put(c);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private JSONArray fetchFromMusicBrainz(String query) {
        JSONArray out = new JSONArray();
        try {
            String cleanQ = query.replaceAll("[^A-Za-z0-9_\\s]", " ").trim();
            String endpoint = "https://musicbrainz.org/ws/2/recording?query="
                    + URLEncoder.encode(cleanQ, StandardCharsets.UTF_8) + "&fmt=json&limit=10";
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", "YouTubeToMusicConverter/1.0.0 ( music-converter-tagger@app.local )");
            headers.put("Accept", "application/json");
            String body = HttpJson.getBody(endpoint, headers, REQUEST_TIMEOUT_MS);
            if (body == null) {
                return out;
            }
            JSONObject json = new JSONObject(body);
            JSONArray recordings = json.optJSONArray("recordings");
            if (recordings == null) {
                return out;
            }
            for (int idx = 0; idx < recordings.length(); idx++) {
                JSONObject rec = recordings.optJSONObject(idx);
                if (rec == null) {
                    continue;
                }
                String artist = "Unknown Artist";
                JSONArray credit = rec.optJSONArray("artist-credit");
                if (credit != null && credit.length() > 0) {
                    JSONObject first = credit.optJSONObject(0);
                    if (first != null && !first.optString("name", "").isEmpty()) {
                        artist = first.optString("name");
                    }
                }
                JSONObject primaryRelease = null;
                JSONArray releases = rec.optJSONArray("releases");
                if (releases != null && releases.length() > 0) {
                    primaryRelease = releases.optJSONObject(0);
                }
                String album = primaryRelease == null ? "" : primaryRelease.optString("title", "");
                if (album.isEmpty()) {
                    album = "Single";
                }
                String year = "";
                if (primaryRelease != null && !primaryRelease.optString("date", "").isEmpty()) {
                    String d = primaryRelease.optString("date");
                    year = d.length() >= 4 ? d.substring(0, 4) : d;
                } else if (!rec.optString("first-release-date", "").isEmpty()) {
                    String d = rec.optString("first-release-date");
                    year = d.length() >= 4 ? d.substring(0, 4) : d;
                }
                String genre = "";
                JSONArray tags = rec.optJSONArray("tags");
                if (tags != null && tags.length() > 0) {
                    JSONObject t0 = tags.optJSONObject(0);
                    if (t0 != null) {
                        String g = t0.optString("name", "");
                        if (!g.isEmpty()) {
                            genre = g.substring(0, 1).toUpperCase(Locale.ROOT) + g.substring(1);
                        }
                    }
                }
                String releaseId = primaryRelease == null ? "" : primaryRelease.optString("id", "");
                String coverUrl = releaseId.isEmpty() ? ""
                        : "https://coverartarchive.org/release/" + releaseId + "/front-500";
                JSONObject c = new JSONObject();
                c.put("id", "mb_" + (rec.has("id") ? rec.optString("id") : String.valueOf(idx)));
                c.put("source", "musicbrainz");
                c.put("title", optOr(rec, "title", "Unknown Title"));
                c.put("artist", artist);
                c.put("album", album);
                c.put("albumArtist", artist);
                c.put("year", year);
                c.put("genre", genre);
                c.put("coverUrl", coverUrl);
                out.put(c);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private JSONArray deduplicateAndRank(List<JSONObject> candidates, String query) {
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        class Scored {
            JSONObject candidate;
            int score;
        }
        List<Scored> scored = new ArrayList<>();
        for (JSONObject c : candidates) {
            int score = 0;
            String cover = c.optString("coverUrl", "");
            if (!cover.isEmpty()) {
                score += 4;
            }
            if (!c.optString("year", "").isEmpty()) {
                score += 3;
            }
            if (!c.optString("genre", "").isEmpty()) {
                score += 2;
            }
            String album = c.optString("album", "");
            if (!album.isEmpty() && !album.toLowerCase(Locale.ROOT).equals("single")) {
                score += 2;
            }
            String source = c.optString("source", "");
            if (source.equals("itunes")) {
                score += 3;
            } else if (source.equals("deezer")) {
                score += 2;
            }
            String titleLower = c.optString("title", "").toLowerCase(Locale.ROOT);
            String artistLower = c.optString("artist", "").toLowerCase(Locale.ROOT);
            if ((!titleLower.isEmpty() && normalizedQuery.contains(titleLower))
                    || (!normalizedQuery.isEmpty() && titleLower.contains(normalizedQuery))) {
                score += 5;
            }
            if (!artistLower.isEmpty() && normalizedQuery.contains(artistLower)) {
                score += 3;
            }
            Scored s = new Scored();
            s.candidate = c;
            s.score = score;
            scored.add(s);
        }
        scored.sort((a, b) -> Integer.compare(b.score, a.score));
        Set<String> seen = new HashSet<>();
        JSONArray deduped = new JSONArray();
        for (Scored s : scored) {
            JSONObject c = s.candidate;
            String sig = c.optString("artist", "").toLowerCase(Locale.ROOT) + "_"
                    + c.optString("title", "").toLowerCase(Locale.ROOT);
            if (!seen.contains(sig)) {
                seen.add(sig);
                deduped.put(c);
            } else if (deduped.length() < 15) {
                String albumSig = sig + "_" + c.optString("album", "").toLowerCase(Locale.ROOT);
                if (!seen.contains(albumSig)) {
                    seen.add(albumSig);
                    deduped.put(c);
                }
            }
        }
        JSONArray result = new JSONArray();
        int limit = Math.min(12, deduped.length());
        for (int i = 0; i < limit; i++) {
            result.put(deduped.opt(i));
        }
        return result;
    }

    private String optOr(JSONObject obj, String key, String fallback) {
        String v = obj.optString(key, "");
        return v.isEmpty() ? fallback : v;
    }

    private String firstNonEmpty(JSONObject obj, String... keys) {
        for (String k : keys) {
            String v = obj.optString(k, "");
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }
}
