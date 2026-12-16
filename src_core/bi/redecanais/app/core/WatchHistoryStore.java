package bi.redecanais.app.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Process;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadFactory;

/**
 * Thread-safe persistent store for "Continuar Assistindo" (Continue Watching).
 * Applies minimum watch tolerance (~3 min, scaled down to 90s for short episodes)
 * and advances completed series episodes to the next episode automatically.
 */
public final class WatchHistoryStore {
    private static final String TAG = "RcWatchHistory";
    private static final String FILE_NAME = "watch_history.json";
    private static final String PREFS_NAME = "rc_watch_prefs";
    private static final String KEY_MIN_WATCH_MIN = "min_watch_minutes";
    private static final String KEY_COMPLETE_PCT = "complete_pct";
    private static final String KEY_EPISODE_NEXT_MAP = "episode_next_map_v1";
    private static final int MAX_ITEMS = 30;
    private static final int MAX_EPISODE_LINKS = 250;
    private static final long RESUME_REWIND_MS = 5000L;

    private final File storageFile;
    private final SharedPreferences prefs;
    private final Object lock = new Object();
    private final List<JSONObject> items = new ArrayList<JSONObject>();
    private final LinkedHashMap<String, JSONObject> episodeNextMap = new LinkedHashMap<String, JSONObject>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> eldest) {
            return size() > MAX_EPISODE_LINKS;
        }
    };
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(final Runnable r) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    } catch (Throwable ignored) {
                    }
                    if (r != null) r.run();
                }
            }, "rc-history-io");
            t.setDaemon(true);
            return t;
        }
    });
    private volatile int minWatchMinutes = 3;
    private volatile int completePct = 80;

    public WatchHistoryStore(Context context) {
        this.storageFile = new File(context.getFilesDir(), FILE_NAME);
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.minWatchMinutes = Math.max(1, Math.min(10, prefs.getInt(KEY_MIN_WATCH_MIN, 3)));
        this.completePct = Math.max(60, Math.min(95, prefs.getInt(KEY_COMPLETE_PCT, 80)));
        loadFromDisk();
        loadEpisodeMap();
    }

    public void shutdown() {
        try {
            ioExecutor.shutdown();
        } catch (Throwable ignored) {
        }
    }

    public static long computeMinSaveThresholdMs(long durationMs) {
        if (durationMs <= 0L) {
            return 180000L;
        }
        long tenPercent = Math.round(durationMs * 0.10d);
        return Math.min(180000L, Math.max(90000L, tenPercent));
    }

    public long computeEffectiveMinSaveMs(long durationMs) {
        long capMs = minWatchMinutes * 60000L;
        if (durationMs <= 0L) {
            return capMs;
        }
        long floorMs = Math.min(capMs, 90000L);
        long tenPercent = Math.round(durationMs * 0.10d);
        return Math.min(capMs, Math.max(floorMs, tenPercent));
    }

    public void setThresholds(int minMinutes, int completePercent) {
        int clampedMin = Math.max(1, Math.min(10, minMinutes));
        int clampedPct = Math.max(60, Math.min(95, completePercent));
        this.minWatchMinutes = clampedMin;
        this.completePct = clampedPct;
        prefs.edit()
                .putInt(KEY_MIN_WATCH_MIN, clampedMin)
                .putInt(KEY_COMPLETE_PCT, clampedPct)
                .apply();
    }

    public String getThresholdsJson() {
        return "{\"minMinutes\":" + minWatchMinutes + ",\"completePct\":" + completePct + "}";
    }

    public void clearAll() {
        synchronized (lock) {
            items.clear();
            saveToDiskLocked();
        }
    }

    public static String normalizeKey(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return "";
        try {
            Uri uri = Uri.parse(trimmed);
            String path = uri.getPath();
            String query = uri.getQuery();
            if (path != null && !path.isEmpty()) {
                String normalizedPath = path.replaceAll("/+$", "");
                if (normalizedPath.isEmpty()) normalizedPath = "/";
                if (query != null && !query.isEmpty()) {
                    return normalizedPath + "?" + query;
                }
                return normalizedPath;
            }
        } catch (Throwable ignored) {
        }
        return trimmed;
    }

    public void recordProgress(String url, String title, String poster, long positionMs, long durationMs) {
        String key = normalizeKey(url);
        if (key.isEmpty() || positionMs < 0L) return;

        synchronized (lock) {
            int existingIdx = findIndexByKey(key);
            double completionRatio = completePct / 100.0d;
            if (durationMs > 0L && ((double) positionMs / (double) durationMs) >= completionRatio) {
                if (existingIdx >= 0) {
                    items.remove(existingIdx);
                    saveToDiskLocked();
                    Log.i(TAG, "Removed completed item (>=" + completePct + "%): " + key);
                }
                return;
            }

            long minSaveMs = computeEffectiveMinSaveMs(durationMs);
            if (positionMs < minSaveMs) {
                return;
            }

            JSONObject prev = (existingIdx >= 0) ? items.remove(existingIdx) : null;
            JSONObject entry = (prev != null) ? prev : new JSONObject();
            try {
                entry.put("key", key);
                entry.put("url", url);
                String safeTitle = (title != null) ? title.trim() : "";
                if (!safeTitle.isEmpty()) {
                    entry.put("title", safeTitle);
                } else if (!entry.has("title")) {
                    entry.put("title", "Continuar assistindo");
                }
                String safePoster = (poster != null) ? poster.trim() : "";
                if (!safePoster.isEmpty()) {
                    entry.put("poster", safePoster);
                } else if (!entry.has("poster")) {
                    entry.put("poster", "");
                }
                entry.put("positionMs", positionMs);
                entry.put("durationMs", Math.max(0L, durationMs));
                entry.put("progressPct", durationMs > 0L ? (int) Math.min(99L, Math.round((positionMs * 100.0d) / durationMs)) : 0);
                entry.put("updatedAt", System.currentTimeMillis());
                items.add(0, entry);
                while (items.size() > MAX_ITEMS) {
                    items.remove(items.size() - 1);
                }
                saveToDiskLocked();
            } catch (Throwable t) {
                Log.w(TAG, "Failed to record watch progress", t);
            }
        }
    }

    public boolean isCompleted(long positionMs, long durationMs) {
        if (durationMs <= 0L || positionMs < 0L) return false;
        double completionRatio = completePct / 100.0d;
        return ((double) positionMs / (double) durationMs) >= completionRatio;
    }

    public void advanceToNextEpisode(String completedUrl, String nextUrl, String nextTitle, String poster) {
        String nextKey = normalizeKey(nextUrl);
        if (nextKey.isEmpty()) {
            markCompleted(completedUrl);
            return;
        }
        String completedKey = normalizeKey(completedUrl);
        synchronized (lock) {
            String inheritedPoster = (poster != null) ? poster.trim() : "";
            if (!completedKey.isEmpty()) {
                int oldIdx = findIndexByKey(completedKey);
                if (oldIdx >= 0) {
                    if (inheritedPoster.isEmpty()) {
                        inheritedPoster = items.get(oldIdx).optString("poster", "");
                    }
                    items.remove(oldIdx);
                }
            }
            int existingNextIdx = findIndexByKey(nextKey);
            JSONObject existingNext = (existingNextIdx >= 0) ? items.remove(existingNextIdx) : null;
            if (existingNext != null && inheritedPoster.isEmpty()) {
                inheritedPoster = existingNext.optString("poster", "");
            }
            JSONObject entry = (existingNext != null) ? existingNext : new JSONObject();
            try {
                entry.put("key", nextKey);
                entry.put("url", nextUrl);
                String safeTitle = (nextTitle != null) ? nextTitle.trim() : "";
                if (!safeTitle.isEmpty()) {
                    entry.put("title", safeTitle);
                } else if (!entry.has("title")) {
                    entry.put("title", "Próximo episódio");
                }
                if (!inheritedPoster.isEmpty()) {
                    entry.put("poster", inheritedPoster);
                } else if (!entry.has("poster")) {
                    entry.put("poster", "");
                }
                if (existingNext == null) {
                    entry.put("positionMs", 0L);
                    entry.put("durationMs", 0L);
                    entry.put("progressPct", 0);
                }
                entry.put("updatedAt", System.currentTimeMillis());
                items.add(0, entry);
                while (items.size() > MAX_ITEMS) {
                    items.remove(items.size() - 1);
                }
                saveToDiskLocked();
            } catch (Throwable t) {
                Log.w(TAG, "Failed to advance continue watching to next episode", t);
            }
        }
    }

    public void markCompleted(String url) {
        remove(url);
    }

    public boolean remove(String urlOrKey) {
        String key = normalizeKey(urlOrKey);
        if (key.isEmpty()) return false;
        synchronized (lock) {
            int idx = findIndexByKey(key);
            if (idx < 0 && urlOrKey != null) {
                idx = findIndexByExactUrl(urlOrKey.trim());
            }
            if (idx >= 0) {
                items.remove(idx);
                saveToDiskLocked();
                return true;
            }
        }
        return false;
    }

    public int getResumePositionMs(String url) {
        String key = normalizeKey(url);
        if (key.isEmpty()) return 0;
        synchronized (lock) {
            int idx = findIndexByKey(key);
            if (idx < 0) return 0;
            JSONObject obj = items.get(idx);
            long pos = obj.optLong("positionMs", 0L);
            long dur = obj.optLong("durationMs", 0L);
            double completionRatio = completePct / 100.0d;
            if (dur > 0L && ((double) pos / (double) dur) >= completionRatio) {
                return 0;
            }
            long minSaveMs = computeEffectiveMinSaveMs(dur);
            if (pos < minSaveMs) {
                return 0;
            }
            long resume = Math.max(0L, pos - RESUME_REWIND_MS);
            if (resume > Integer.MAX_VALUE) {
                return Integer.MAX_VALUE;
            }
            return (int) resume;
        }
    }

    public String toJsonString() {
        synchronized (lock) {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < items.size(); i++) {
                arr.put(items.get(i));
            }
            return arr.toString();
        }
    }

    private int findIndexByKey(String key) {
        for (int i = 0; i < items.size(); i++) {
            if (key.equals(items.get(i).optString("key", ""))) {
                return i;
            }
        }
        return -1;
    }

    private int findIndexByExactUrl(String url) {
        for (int i = 0; i < items.size(); i++) {
            if (url.equals(items.get(i).optString("url", ""))) {
                return i;
            }
        }
        return -1;
    }

    private void loadFromDisk() {
        synchronized (lock) {
            items.clear();
            if (!storageFile.exists()) return;
            FileInputStream fis = null;
            try {
                fis = new FileInputStream(storageFile);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                JSONArray arr = new JSONArray(new String(bos.toByteArray(), "UTF-8"));
                for (int i = 0; i < arr.length() && items.size() < MAX_ITEMS; i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj != null && !obj.optString("url", "").isEmpty()) {
                        items.add(obj);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed to load watch history", t);
            } finally {
                if (fis != null) {
                    try { fis.close(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private void saveToDiskLocked() {
        final String payload;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < items.size(); i++) {
                arr.put(items.get(i));
            }
            payload = arr.toString();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to serialize watch history", t);
            return;
        }
        try {
            ioExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    writePayloadToDisk(payload);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void writePayloadToDisk(String payload) {
        File tmp = new File(storageFile.getParentFile(), FILE_NAME + ".tmp");
        FileOutputStream fos = null;
        try {
            byte[] data = payload.getBytes("UTF-8");
            fos = new FileOutputStream(tmp);
            fos.write(data);
            fos.getFD().sync();
            fos.close();
            fos = null;
            if (!tmp.renameTo(storageFile)) {
                if (storageFile.exists()) storageFile.delete();
                tmp.renameTo(storageFile);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save watch history", t);
        } finally {
            if (fos != null) {
                try { fos.close(); } catch (Throwable ignored) {}
            }
        }
    }

    public void saveEpisodeQueue(JSONArray queue, String seriesTitle, String poster) {
        if (queue == null || queue.length() < 2) return;
        String safeSeries = (seriesTitle != null) ? seriesTitle.trim() : "";
        String safePoster = (poster != null) ? poster.trim() : "";
        synchronized (lock) {
            boolean changed = false;
            for (int i = 0; i < queue.length() - 1; i++) {
                JSONObject cur = queue.optJSONObject(i);
                JSONObject nxt = queue.optJSONObject(i + 1);
                if (cur == null || nxt == null) continue;
                String curKey = normalizeKey(cur.optString("url", ""));
                String nextUrl = nxt.optString("url", "").trim();
                String nextTitle = nxt.optString("title", "").trim();
                if (curKey.isEmpty() || nextUrl.isEmpty()) continue;
                try {
                    JSONObject val = new JSONObject();
                    val.put("nextUrl", nextUrl);
                    val.put("nextTitle", nextTitle.isEmpty() ? ("Episódio " + (i + 2)) : nextTitle);
                    if (!safeSeries.isEmpty()) val.put("seriesTitle", safeSeries);
                    if (!safePoster.isEmpty()) val.put("poster", safePoster);
                    episodeNextMap.put(curKey, val);
                    changed = true;
                } catch (Throwable ignored) {}
            }
            if (changed) {
                saveEpisodeMapLocked();
            }
        }
    }

    public void saveSingleNextEpisode(String currentUrl, String nextUrl, String nextTitle, String seriesTitle, String poster) {
        String curKey = normalizeKey(currentUrl);
        if (curKey.isEmpty() || nextUrl == null || nextUrl.trim().isEmpty()) return;
        synchronized (lock) {
            try {
                JSONObject val = new JSONObject();
                val.put("nextUrl", nextUrl.trim());
                val.put("nextTitle", (nextTitle != null && !nextTitle.trim().isEmpty()) ? nextTitle.trim() : "Próximo Episódio");
                if (seriesTitle != null && !seriesTitle.trim().isEmpty()) val.put("seriesTitle", seriesTitle.trim());
                if (poster != null && !poster.trim().isEmpty()) val.put("poster", poster.trim());
                episodeNextMap.put(curKey, val);
                saveEpisodeMapLocked();
            } catch (Throwable ignored) {}
        }
    }

    public JSONObject getNextEpisodeInfo(String currentUrl) {
        String curKey = normalizeKey(currentUrl);
        if (curKey.isEmpty()) return null;
        synchronized (lock) {
            return episodeNextMap.get(curKey);
        }
    }

    private void loadEpisodeMap() {
        synchronized (lock) {
            episodeNextMap.clear();
            try {
                String raw = prefs.getString(KEY_EPISODE_NEXT_MAP, "");
                if (raw == null || raw.isEmpty()) return;
                JSONObject root = new JSONObject(raw);
                Iterator<String> it = root.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject v = root.optJSONObject(k);
                    if (k != null && !k.isEmpty() && v != null && !v.optString("nextUrl", "").isEmpty()) {
                        episodeNextMap.put(k, v);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed to load episode next map", t);
            }
        }
    }

    private void saveEpisodeMapLocked() {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, JSONObject> entry : episodeNextMap.entrySet()) {
                root.put(entry.getKey(), entry.getValue());
            }
            prefs.edit().putString(KEY_EPISODE_NEXT_MAP, root.toString()).apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save episode next map", t);
        }
    }
}
